package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.mapper.StoreInventoryHistoryMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.InventoryScope;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StoreInventoryHistoryVO;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;


import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Service
public class StoreInventoryHistoryServiceImpl extends ServiceImpl<StoreInventoryHistoryMapper, StoreInventoryHistoryEntity> implements StoreInventoryHistoryService {

    @Resource
    private OfferLedger ledger;
    @Resource
    private LocationService locations;

    /**
     * 单线程写库，队列有界（500 批）：H2 写慢时由调用方线程直接执行写入（CallerRunsPolicy），
     * 形成背压，避免无界队列在低内存下无限堆积。实体映射在提交线程完成，
     * 异步线程只读不可变快照，不与主流程共享可变 StoreInfo。
     */
    private final ExecutorService inventoryExecutor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(500),
            r -> {
                Thread t = new Thread(r, "inventory-history-writer");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.CallerRunsPolicy());

    @PreDestroy
    public void shutdown() {
        inventoryExecutor.shutdown();
        try {
            if (!inventoryExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                inventoryExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            inventoryExecutor.shutdownNow();
        }
    }

    @Override
    public void insertBatch(List<StoreInfo> list, Integer cityCode, Long locationId) {
        if (list == null || list.isEmpty()) {
            return;
        }
        // 城市/定位归属必须存在，否则这条记录写进去就是"无主数据"，
        // 后续任何位置的快照池都可能读到它（2026-10-27 串店事故）。
        if (cityCode == null || locationId == null) {
            log.warn("库存历史写入缺少城市/定位归属，已丢弃本批 {} 条（cityCode={}, locationId={}）",
                    list.size(), cityCode, locationId);
            return;
        }
        long now = System.currentTimeMillis();
        List<OfferLedger.Reading> entities = list.stream()
                .filter(Objects::nonNull)
                .filter(s -> !s.isHistorical() && s.getStoreTypeEnum() != null && s.getStoreTypeEnum().isRawActivity())
                .filter(s -> s.getLeftNumber() != null && s.getName() != null)
                .map(storeInfo -> {
                    StoreInventoryHistoryEntity entity = new StoreInventoryHistoryEntity();
                    entity.setName(storeInfo.getName().substring(0,Math.min(255,storeInfo.getName().length())));
                    String uniqId = storeInfo.getUniqId() != null ? storeInfo.getUniqId() : "";
                    entity.setUniqueId(uniqId.length() > 250 ? uniqId.substring(0, 250) : uniqId);
                    entity.setInventory(storeInfo.getLeftNumber());
                    entity.setStoreType(storeInfo.getStoreTypeEnum());
                    String rawSkuId = storeInfo.getPromotionId() != null ? storeInfo.getPromotionId() : "";
                    entity.setSkuId(rawSkuId.length() > 250 ? rawSkuId.substring(0, 250) : rawSkuId);
                    entity.setSkuName(buildSkuName(storeInfo));
                    entity.setCityCode(cityCode);
                    entity.setLocationId(locationId);
                    return ledger.prepare(storeInfo,entity,now);
                })
                .toList();
        if (entities.isEmpty()) {
            return;
        }
        inventoryExecutor.execute(() -> {
            try {
                ledger.write(entities);
            } catch (Exception e) {
                log.error("异步保存库存历史失败", e);
            }
        });
    }

    @Override
    public InventoryScope ownedScope(String uniqueId, Long locationId, StoreTypeEnum storeType) {
        if (locationId!=null) {
            var owned = locations.getOwnedLocation(locationId);
            return new InventoryScope(owned.getId(),owned.getCityCode(),storeType);
        }
        // 兼容旧链接，只取当前账号对这家店最近一次有记录的地址和渠道。
        var owned = locations.getAll();
        if (!owned.isEmpty()) {
            var latest = lambdaQuery().eq(StoreInventoryHistoryEntity::getUniqueId,uniqueId)
                    .eq(storeType!=null,StoreInventoryHistoryEntity::getStoreType,storeType)
                    .and(q -> {
                        for (var loc : owned) {
                            q.or(w -> w.eq(StoreInventoryHistoryEntity::getLocationId,loc.getId())
                                    .eq(StoreInventoryHistoryEntity::getCityCode,loc.getCityCode()));
                        }
                    }).orderByDesc(StoreInventoryHistoryEntity::getCreateTime)
                    .orderByDesc(StoreInventoryHistoryEntity::getId).last("limit 1").one();
            if (latest!=null) return new InventoryScope(latest.getLocationId(),latest.getCityCode(),latest.getStoreType());
        }
        return new InventoryScope(-1L,-1,storeType);
    }

    @Override
    public List<StoreInventoryHistoryVO> listTodayByUniqueId(String uniqueId, InventoryScope scope) {
        // 获取今天的开始时间和结束时间
        LocalDateTime todayStart = LocalDateTime.now().withHour(0).withMinute(0).withSecond(0).withNano(0);
        LocalDateTime todayEnd = todayStart.plusDays(1);
        List<StoreInventoryHistoryEntity> entities = scope.filter(lambdaQuery())
                .eq(StoreInventoryHistoryEntity::getUniqueId, uniqueId)
                .between(StoreInventoryHistoryEntity::getCreateTime, todayStart, todayEnd)
                .orderByAsc(StoreInventoryHistoryEntity::getCreateTime)
                .orderByAsc(StoreInventoryHistoryEntity::getId)
                .list();
        // 根据创建时间正序排列后，按 skuId 分组，对每组内连续相同 inventory 的记录去重：
        // 每个连续区间只保留第一条和最后一条（区间长度为 1 时保留该条）
        var grouped = entities.stream().collect(Collectors.groupingBy(InventoryScope.Tier::of,
                LinkedHashMap::new, Collectors.toList()));

        List<StoreInventoryHistoryEntity> deduped = getStoreInventoryHistoryEntities(grouped);
        return deduped.stream()
                .map(entity -> {
                    StoreInventoryHistoryVO vo = new StoreInventoryHistoryVO();
                    BeanUtils.copyProperties(entity, vo);
                    return vo;
                })
                .toList();
    }

    private static List<StoreInventoryHistoryEntity> getStoreInventoryHistoryEntities(Map<InventoryScope.Tier, List<StoreInventoryHistoryEntity>> grouped) {
        List<StoreInventoryHistoryEntity> deduped = new ArrayList<>();
        for (List<StoreInventoryHistoryEntity> group : grouped.values()) {
            int size = group.size();
            for (int i = 0; i < size; i++) {
                StoreInventoryHistoryEntity current = group.get(i);
                boolean isFirstOfRun = i == 0
                        || !Objects.equals(current.getInventory(), group.get(i - 1).getInventory());
                boolean isLastOfRun = i == size - 1
                        || !Objects.equals(current.getInventory(), group.get(i + 1).getInventory());
                if (isFirstOfRun || isLastOfRun) {
                    deduped.add(current);
                }
            }
        }
        return deduped;
    }

    private String buildSkuName(StoreInfo storeInfo) {
        if (Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.XC_MANJIAN)
                || Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.WM_MANJIAN)
                || Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.XX_MANJIAN)) {
            return "满" + stripTrailingZeros(storeInfo.getPrice()) + "返" + stripTrailingZeros(storeInfo.getRebatePrice());
        }
        if (Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.XC_MTSJ)
                || Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.WM_MTSJ)
                || Objects.equals(storeInfo.getStoreTypeEnum(), StoreTypeEnum.XX_MTSJ)) {
            return "返" + stripTrailingZeros(storeInfo.getRebateRatio()) + "%最高" + stripTrailingZeros(storeInfo.getRebateMax());
        }
        return "未知";
    }

    private String stripTrailingZeros(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.stripTrailingZeros().toPlainString();
    }
}
