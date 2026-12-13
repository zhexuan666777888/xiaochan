package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.InventoryScope;
import io.github.xiaocan.model.vo.RestockEventVO;
import io.github.xiaocan.model.vo.StoreScheduleProfileVO;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.StoreScheduleAnalysisService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class StoreScheduleAnalysisServiceImpl implements StoreScheduleAnalysisService {

    @Resource
    private StoreInventoryHistoryService storeInventoryHistoryService;

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    @Override
    public StoreScheduleProfileVO analyzeScheduleProfile(String uniqueId, int days, InventoryScope scope) {
        if (days <= 0) {
            days = 7;
        }

        LocalDateTime startTime = LocalDateTime.now().minusDays(days).withHour(0).withMinute(0).withSecond(0);
        List<StoreInventoryHistoryEntity> historyList = scope.filter(storeInventoryHistoryService.lambdaQuery())
                .eq(StoreInventoryHistoryEntity::getUniqueId, uniqueId)
                .ge(StoreInventoryHistoryEntity::getCreateTime, startTime)
                .orderByAsc(StoreInventoryHistoryEntity::getCreateTime)
                .orderByAsc(StoreInventoryHistoryEntity::getId)
                .list();

        String storeName = historyList.isEmpty() ? "未知门店" : historyList.get(0).getName();

        if (historyList.size() < 2) {
            return StoreScheduleProfileVO.builder()
                    .uniqueId(uniqueId)
                    .storeName(storeName)
                    .predictedTimes(Collections.emptyList())
                    .difficulty("UNKNOWN")
                    .difficultyDesc("暂无足够历史库存监控数据")
                    .avgStockoutMinutes(null)
                    .totalRestockCount(0)
                    .recommendAdvanceNoticeMinutes(5)
                    .hourlyDistribution(new ArrayList<>(Collections.nCopies(24, 0)))
                    .recentEvents(Collections.emptyList())
                    .build();
        }

        // 同一编号的不同门槛不能彼此触发放单边沿。
        var skuGroups = historyList.stream().collect(Collectors.groupingBy(InventoryScope.Tier::of,
                LinkedHashMap::new, Collectors.toList()));

        List<RestockEventVO> allEvents = new ArrayList<>();
        int[] hourlyDistribution = new int[24];

        for (List<StoreInventoryHistoryEntity> records : skuGroups.values()) {
            for (int i = 1; i < records.size(); i++) {
                StoreInventoryHistoryEntity prev = records.get(i - 1);
                StoreInventoryHistoryEntity curr = records.get(i);
                if (curr.getInventory() == null || prev.getInventory() == null || curr.getInventory() <= prev.getInventory()) {
                    continue;
                }

                int restockAmount = curr.getInventory() - prev.getInventory();
                long gapMinutes = (prev.getCreateTime() != null && curr.getCreateTime() != null)
                        ? Duration.between(prev.getCreateTime(), curr.getCreateTime()).toMinutes()
                        : 0;

                // 过滤噪声：
                // 1) 若上一刻仍有库存(prev > 0)且仅增加 1 份，大概率是单个用户退单回流而非商家批量放单；
                // 2) 若两次采样间隔超过 180 分钟（例如隔夜停采后次日首次拉取），不能把首次拉取时刻当成精确放单时刻（除非是从 0 跃迁且在当日内）
                if (prev.getInventory() > 0 && restockAmount < 2) {
                    continue;
                }
                if (gapMinutes > 180 && (prev.getCreateTime() == null
                        || !prev.getCreateTime().toLocalDate().equals(curr.getCreateTime().toLocalDate()))) {
                    continue;
                }

                LocalDateTime restockTime = curr.getCreateTime();
                int hour = restockTime.getHour();
                hourlyDistribution[hour]++;

                // 寻找该次放单后何时降为 0（计算抢光耗时）
                Double stockoutMinutes = null;
                boolean isStockout = false;
                for (int j = i + 1; j < records.size(); j++) {
                    StoreInventoryHistoryEntity future = records.get(j);
                    if (future.getInventory() != null && future.getInventory() == 0) {
                        long seconds = Duration.between(restockTime, future.getCreateTime()).getSeconds();
                        stockoutMinutes = Math.max(0.1, Math.round((seconds / 60.0) * 10.0) / 10.0);
                        isStockout = true;
                        break;
                    }
                    // 如果中途又有新的补货，终止本次追踪
                    if (future.getInventory() != null && future.getInventory() > records.get(j - 1).getInventory()) {
                        break;
                    }
                }

                RestockEventVO event = RestockEventVO.builder()
                        .eventTime(restockTime)
                        .timeOfDay(restockTime.format(TIME_FORMATTER))
                        .skuName(curr.getSkuName())
                        .restockAmount(restockAmount)
                        .stockoutDurationMinutes(stockoutMinutes)
                        .isStockout(isStockout)
                        .build();
                allEvents.add(event);
            }
        }

        // 按事件发生时间倒序排列
        allEvents.sort((a, b) -> b.getEventTime().compareTo(a.getEventTime()));

        // 2. 统计聚类高发放单时刻（以就近 15 分钟窗口四舍五入聚合，使 10:59 与 11:01 归一到 11:00）
        Map<String, Integer> timeSlotCounts = new HashMap<>();
        for (RestockEventVO event : allEvents) {
            LocalDateTime t = event.getEventTime();
            LocalDateTime rounded = t.plusMinutes(7);
            int minuteSlot = (rounded.getMinute() / 15) * 15;
            String slotKey = String.format("%02d:%02d", rounded.getHour(), minuteSlot);
            timeSlotCounts.put(slotKey, timeSlotCounts.getOrDefault(slotKey, 0) + 1);
        }

        // 提取频次最高的前 3 个时间窗口作为预测开抢时间
        List<String> predictedTimes = timeSlotCounts.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(3)
                .map(Map.Entry::getKey)
                .sorted()
                .toList();

        // 3. 计算平均抢光耗时与抢单难度
        List<Double> stockoutList = allEvents.stream()
                .map(RestockEventVO::getStockoutDurationMinutes)
                .filter(Objects::nonNull)
                .toList();

        Double avgMinutes = null;
        String difficulty = "UNKNOWN";
        String difficultyDesc = "放单规律分析中";

        if (!stockoutList.isEmpty()) {
            double sum = stockoutList.stream().mapToDouble(Double::doubleValue).sum();
            avgMinutes = Math.round((sum / stockoutList.size()) * 10.0) / 10.0;

            if (avgMinutes < 2.0) {
                difficulty = "EXTREME";
                difficultyDesc = String.format("🔥 秒光极难抢 (平均约 %s 分钟抢光，必须卡点)", avgMinutes);
            } else if (avgMinutes <= 5.0) {
                difficulty = "HARD";
                difficultyDesc = String.format("⚡ 手慢无 (平均约 %s 分钟抢光，建议提前准备)", avgMinutes);
            } else if (avgMinutes <= 15.0) {
                difficulty = "MEDIUM";
                difficultyDesc = String.format("⏳ 难度中等 (平均约 %s 分钟抢光)", avgMinutes);
            } else {
                difficulty = "EASY";
                difficultyDesc = String.format("☕ 充裕平缓 (平均可持续 %s 分钟)", avgMinutes);
            }
        } else if (!allEvents.isEmpty()) {
            difficultyDesc = "名额释放后消耗较平缓，或尚未检测到抢光事件";
        }

        List<Integer> hourlyList = new ArrayList<>();
        for (int count : hourlyDistribution) {
            hourlyList.add(count);
        }

        return StoreScheduleProfileVO.builder()
                .uniqueId(uniqueId)
                .storeName(storeName)
                .predictedTimes(predictedTimes)
                .difficulty(difficulty)
                .difficultyDesc(difficultyDesc)
                .avgStockoutMinutes(avgMinutes)
                .totalRestockCount(allEvents.size())
                .recommendAdvanceNoticeMinutes(5)
                .hourlyDistribution(hourlyList)
                .recentEvents(allEvents.stream().limit(10).toList())
                .build();
    }
}
