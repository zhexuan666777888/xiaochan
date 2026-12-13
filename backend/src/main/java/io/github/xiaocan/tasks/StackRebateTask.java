package io.github.xiaocan.tasks;

import com.alibaba.fastjson2.JSON;
import io.github.xiaocan.constant.StoreConstant;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StackRebateExtNotifyConfig;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.model.entity.TaskExecHistoryEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.enums.NotifyFrequencyEnums;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.StorePushedHistoryService;
import io.github.xiaocan.util.StoreNameMatcher;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 叠加套利免单/低价外卖监控定时任务
 */
@Component
@Slf4j
public class StackRebateTask extends BaseTask {

    @Resource
    private StoreCompareService storeCompareService;
    @Resource
    private MonitoryConfigService monitoryConfigService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;

    /**
     * 静态兜底调度（每分钟心跳一次，仅处理未配置 cron 的启用配置）。
     * <p>
     * 真正的执行频率由配置里的 intervalMinutes 决定，在 BaseTask.runSingle 中按
     * 「距上次执行是否已满间隔」判断，这里只负责按分钟粒度唤醒。
     */
    @Scheduled(cron = "0 * * * * ?")
    public void start() {
        try {
            List<MonitorConfigEntity> all = monitoryConfigService.listWithoutCron(
                    MonitorTypeEnums.STACK_REBATE, MonitorConfigStatusEnums.ENABLE);
            if (all.isEmpty()) {
                return;
            }
            // 错峰启动：随机抖动 1~5 秒，避免与其它整点定时任务在 :00.000 瞬间并发撞击上游
            long initialJitter = java.util.concurrent.ThreadLocalRandom.current().nextLong(1000, 5000);
            Thread.sleep(initialJitter);
            log.info("开始执行叠加套利定时任务（抖动延迟 {}ms），待检查配置: {} 个", initialJitter, all.size());
            // 单个配置的异常不能中断本轮，必须逐配置隔离
            for (MonitorConfigEntity config : all) {
                try {
                    execute(config, false);
                    // 多配置之间添加 500~1500ms 随机间隔，避免密集突发
                    Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(500, 1500));
                } catch (Exception e) {
                    log.error("叠加套利 configId: {} 执行异常，跳过后继续其余配置", config.getId(), e);
                }
            }
        } catch (Exception e) {
            log.error("执行叠加套利定时任务异常", e);
        }
    }

    /**
     * 按配置执行任务入口
     *
     * @param cronDriven true 表示由 cron 动态调度器触发
     */
    public void execute(MonitorConfigEntity notifyConfig, boolean cronDriven) {
        StackRebateExtNotifyConfig extConfig = parseExtConfig(notifyConfig);
        NotifyFrequencyEnums remindFrequency = extConfig.getRemindFrequency() != null
                ? extConfig.getRemindFrequency() : NotifyFrequencyEnums.DAILY;

        // 配了执行间隔时，频率完全由「时间窗 + 间隔」控制；
        // 这里的「今日已提醒则整天不再跑」是给没有间隔字段的老配置兜底的，必须让开，
        // 否则间隔监控一天只会跑一次。
        boolean intervalDriven = notifyConfig.getIntervalMinutes() != null && notifyConfig.getIntervalMinutes() > 0;
        if (!intervalDriven && remindFrequency == NotifyFrequencyEnums.DAILY && hasPushedToday(notifyConfig.getId())) {
            log.info("叠加套利 configId: {} 今日已提醒，跳过本次执行", notifyConfig.getId());
            return;
        }
        runSingle(notifyConfig, cronDriven);
    }

    private boolean hasPushedToday(Integer notifyConfigId) {
        return storePushedHistoryService.lambdaQuery()
                .eq(StorePushedHistoryEntity::getNotifyConfigId, notifyConfigId)
                .ge(StorePushedHistoryEntity::getCreateTime, LocalDateTime.now().withHour(0).withMinute(0).withSecond(0))
                .last("limit 1")
                .oneOpt().isPresent();
    }

    @Override
    protected List<StoreInfo> fetchStoreInfos(MonitorConfigEntity notifyConfig, TaskExecHistoryEntity execHistory, LocationEntity location) {
        execHistory.setNotifyType(MonitorTypeEnums.STACK_REBATE);

        StoreCompareQueryDTO queryDTO = new StoreCompareQueryDTO();
        queryDTO.setLocationId(location.getId());
        queryDTO.setCityCode(location.getCityCode());
        queryDTO.setLongitude(location.getLongitude());
        queryDTO.setLatitude(location.getLatitude());
        queryDTO.setOnlyOverlap(true);
        queryDTO.setAvailabilityFilter("AVAILABLE"); // 只取可抢的

        List<StackRebateVO> opportunities = storeCompareService.findStackRebateOpportunities(queryDTO);
        var status = storeCompareService.getPoolStatus(location.getLongitude(), location.getLatitude(),
                null, location.getId(), location.getCityCode());
        // 没查全时仍可处理其他已确认的机会，不能占用下一次正常检查的间隔。
        if (status != null && status.getChannelIssues() != null
                && status.getChannelIssues().containsKey("小蚕满减")) {
            if (status.isXcListUnavailable() && XiaochanHttp.nextAllowedAt(XiaochanHttp.METHOD_LIST) == null) {
                // 此进程内列表已停用。其他渠道维持正常提醒间隔，无需每分钟重复检查。
                execHistory.setRemark("小蚕列表已暂停，本轮仅核对其他可用渠道");
            } else {
                execHistory.setSuccess(false);
                execHistory.setRemark("小蚕满减未查全，仅核对本轮已确认的活动");
            }
        }
        // 城市归属兜底校验：店名里若带明确的外地城市/商圈标识，直接丢弃。
        // 这是最后一道防线 —— 上游对超出配送圈的门店不返回 distance（null），
        // 而 null 距离在历史实现里被放行，导致泰州页面出现过广州/深圳/桂林的门店。
        // 名称为主、城市编码为辅，不依赖上游任何字段。
        List<StackRebateVO> local = filterByCity(opportunities, location.getCityCode());
        if (local.size() != opportunities.size()) {
            log.warn("configId: {} 叠加机会城市归属校验：{} 条 -> {} 条（剔除 {} 条异地门店）",
                    notifyConfig.getId(), opportunities.size(), local.size(),
                    opportunities.size() - local.size());
        }
        return toStoreInfos(local);
    }

    /**
     * 按城市归属过滤叠加机会。
     * <p>
     * 复用 {@link StoreNameMatcher#isStoreInCity(String, Integer)} 的统一词表，
     * 避免各处各写一份、口径不一。
     *
     * @param opportunities 待过滤机会
     * @param cityCode      当前定位的行政区划编码（6 位）
     */
    static List<StackRebateVO> filterByCity(List<StackRebateVO> opportunities, Integer cityCode) {
        if (opportunities == null || opportunities.isEmpty()) {
            return Collections.emptyList();
        }
        return opportunities.stream()
                .filter(vo -> StringUtils.isNotBlank(vo.getStoreName())
                        && StoreNameMatcher.isStoreInCity(vo.getStoreName(), cityCode))
                .toList();
    }

    /**
     * 把叠加机会转成统一的门店模型（纯转换，无 IO，便于单测锁死时段字段口径）。
     */
    static List<StoreInfo> toStoreInfos(List<StackRebateVO> opportunities) {
        if (opportunities == null || opportunities.isEmpty()) {
            return Collections.emptyList();
        }
        // 将 StackRebateVO 转换为统一的 StoreInfo
        List<StoreInfo> storeInfos = new ArrayList<>();
        for (StackRebateVO vo : opportunities) {
            StoreInfo xc = vo.getXiaochanStore();
            StoreInfo ratio = vo.getRatioStore();

            if (vo.isHistorical() || (xc != null && xc.isHistorical()) || (ratio != null && ratio.isHistorical())) continue;
            StoreInfo s = new StoreInfo();
            s.setName(vo.getStoreName());
            s.setIcon(vo.getIcon());
            s.setDistanceStr(vo.getDistanceStr());
            s.setDistance(xc != null ? xc.getDistance() : null);
            s.setUniqId(xc != null && StringUtils.isNotBlank(xc.getUniqId()) ? xc.getUniqId() : vo.getStoreName());
            s.setPromotionId(xc != null ? xc.getPromotionId() : "");
            s.setPrice(vo.getFullPayPrice()); // 实付门槛
            s.setRebatePrice(vo.getTotalRebate()); // 叠加总返现
            s.setRebateRatio(vo.getRebateRatio()); // 比例返百分比
            s.setRebateMax(vo.getRebateMax()); // 比例返最高限额
            // 时段落库口径：start/end 必须是单值 HH:mm，不能是 "10:00-23:59" 这种范围串。
            // 旧实现直接把 vo.getXcTimeRange()（本身就是范围串）塞进 startTime，
            // 读取侧 LocalTime.parse 必然失败；而读取侧失败时又兜底成"全天命中"，
            // 等于时段的双平台约束彻底失效，已过抢单时段的门店照样会被推荐与推送。
            // 这里统一拆成「起 / 止」两个单值，拆不动时才退回全天。
            String[] xcRange = io.github.xiaocan.util.StackRebateCalculator.splitTimeRange(vo.getXcTimeRange());
            String[] commonRange = io.github.xiaocan.util.StackRebateCalculator.splitTimeRange(vo.getCommonTimeRange());
            // 优先用「共同可抢时段」：它才是真正能下单的窗口。
            boolean commonUsable = !"全天".equals(commonRange[0]) && !"全天".equals(commonRange[1]);
            boolean xcUsable = !"全天".equals(xcRange[0]) && !"全天".equals(xcRange[1]);
            if (commonUsable) {
                s.setStartTime(commonRange[0]);
                s.setEndTime(commonRange[1]);
            } else if (xcUsable) {
                s.setStartTime(xcRange[0]);
                s.setEndTime(xcRange[1]);
            } else {
                s.setStartTime("00:00");
                s.setEndTime("23:59");
            }
            s.setRebateConditionStr(vo.getBadgeText()); // 标签描述：如 🔥 0元免单并倒赚X元
            s.setLeftNumber(xc != null && xc.getLeftNumber() != null ? xc.getLeftNumber() : 1);
            // 关键：这里存的是"叠加后的派生物"，不是上游原始活动。
            // 必须打上 STACK_REBATE 标记，否则会被历史池读回来当成小蚕满减/比例返活动，
            // 导致 26 - 21.19 - 8.19 = -3.38 这种"自己和自己叠加"的幽灵免单。
            s.setStoreTypeEnum(StoreTypeEnum.STACK_REBATE);
            s.setType(1); // 美团
            s.setStoreCategory(vo.getRatioPlatformName()); // 记录比例返平台名称
            storeInfos.add(s);
        }
        return storeInfos;
    }

    @Override
    protected List<StoreInfo> filterStoreInfos(MonitorConfigEntity notifyConfig, List<StoreInfo> storeInfos) {
        StackRebateExtNotifyConfig extConfig = parseExtConfig(notifyConfig);
        boolean onlyFree = Boolean.TRUE.equals(extConfig.getOnlyFreeMeal());
        BigDecimal maxCost = extConfig.getMaxNetCost() != null
                ? extConfig.getMaxNetCost() : StackRebateExtNotifyConfig.DEFAULT_MAX_NET_COST;
        int maxDist = extConfig.getMaxDistance() != null ? extConfig.getMaxDistance() : StoreConstant.MAX_DISTANCE;
        boolean limitDist = Boolean.TRUE.equals(extConfig.getLimitDistance());
        List<String> targetNames = extConfig.getTargetStoreNames();

        int total = storeInfos.size();
        List<StoreInfo> passed = storeInfos.stream()
                // 1. 库存必须大于0
                .filter(s -> s.getLeftNumber() != null && s.getLeftNumber() > 0)
                // 2. 价格门槛过滤：0元免单 或 净成本 <= maxCost
                .filter(s -> {
                    // fetchStoreInfos 保证 price/rebatePrice 必有值，这里仍判空兜底脏数据
                    if (s.getPrice() == null || s.getRebatePrice() == null) {
                        return false;
                    }
                    BigDecimal netCost = s.getPrice().subtract(s.getRebatePrice());
                    if (onlyFree) {
                        return netCost.compareTo(BigDecimal.ZERO) <= 0;
                    } else {
                        return netCost.compareTo(maxCost) <= 0;
                    }
                })
                // 3. 指定店铺白名单过滤（若配置了白名单）
                .filter(s -> {
                    if (targetNames == null || targetNames.isEmpty()) {
                        return true;
                    }
                    String cleanStoreName = StoreNameMatcher.cleanName(s.getName());
                    return targetNames.stream().anyMatch(target -> {
                        String cleanTarget = StoreNameMatcher.cleanName(target);
                        return cleanStoreName.contains(cleanTarget) || cleanTarget.contains(cleanStoreName);
                    });
                })
                // 4. 距离限制
                //    【事故复盘】原实现是 `s.getDistance() == null || s.getDistance() <= maxDist` ——
                //    null 直接放行。而 null 恰恰是「上游没算出距离」的信号：门店根本不在配送圈内
                //    （不在范围内上游不返回 distance），或者是异地门店。线上实测：
                //    location_id=1（泰州）的叠加推送里，所有外地门店（广州车陂南/员村、深圳沙井、
                //    桂林、鹰潭…）的 distance_str 全是 null，而泰州本地店都有 1.3km/2.7km 这样的值。
                //    所以 null 必须按「不可达」处理，不能放行。
                .filter(s -> {
                    Integer dist = s.getDistance();
                    if (dist == null) {
                        // 没有距离 = 无法证明在配送范围内，一律不推送
                        return false;
                    }
                    if (!limitDist) {
                        return true;
                    }
                    return dist <= maxDist;
                })
                .toList();

        // 5. 防骚扰去重：当天已通知过的门店活动不重复推。
        //    单独拆出来是为了让"到底是没有符合条件的店、还是全被去重吃掉"在日志里可区分——
        //    旧实现两者都只打一句「没有满足条件的门店活动」，命中一次之后一整天都写这句，
        //    看起来像"监控在跑但没有数据"，实际是去重静默，无法排查。
        List<StoreInfo> result = passed.stream()
                .filter(s -> storePushedHistoryService.findByNotifyIdAndUniqIdToday(notifyConfig.getId(), s.getUniqId()) == null)
                .toList();

        if (result.size() != passed.size()) {
            log.info("configId: {} 叠加套利去重：通过筛选 {} 条，其中 {} 条今天已推送过被静默，剩余 {} 条",
                    notifyConfig.getId(), passed.size(), passed.size() - result.size(), result.size());
        } else if (passed.isEmpty()) {
            log.info("configId: {} 叠加套利筛选后无候选（原始 {} 条均未通过库存/净成本/白名单/距离条件），非去重导致",
                    notifyConfig.getId(), total);
        }
        return result;
    }

    @Override
    protected void afterSuccess(MonitorConfigEntity notifyConfig, List<StoreInfo> availableStores) {
        super.afterSuccess(notifyConfig, availableStores);
        if (!availableStores.isEmpty() && notifyConfig.getType() == MonitorTypeEnums.STACK_REBATE) {
            // 配了执行间隔时不做「仅提醒一次就自动停用」，否则间隔监控失去意义
            boolean intervalDriven = notifyConfig.getIntervalMinutes() != null && notifyConfig.getIntervalMinutes() > 0;
            if (intervalDriven) {
                return;
            }
            StackRebateExtNotifyConfig extConfig = parseExtConfig(notifyConfig);
            NotifyFrequencyEnums remindFrequency = extConfig.getRemindFrequency();
            if (remindFrequency == NotifyFrequencyEnums.ONCE) {
                log.info("叠加套利 configId: {} 配置为仅提醒一次，执行后自动停用", notifyConfig.getId());
                monitoryConfigService.toggleStatus(notifyConfig.getId(), MonitorConfigStatusEnums.DISABLE);
            }
        }
    }

    private StackRebateExtNotifyConfig parseExtConfig(MonitorConfigEntity notifyConfig) {
        if (StringUtils.isBlank(notifyConfig.getExtConfig())) {
            return new StackRebateExtNotifyConfig();
        }
        try {
            return JSON.parseObject(notifyConfig.getExtConfig(), StackRebateExtNotifyConfig.class);
        } catch (Exception e) {
            log.warn("解析叠加套利配置失败 configId: {}, extConfig: {}", notifyConfig.getId(), notifyConfig.getExtConfig());
            return new StackRebateExtNotifyConfig();
        }
    }
}
