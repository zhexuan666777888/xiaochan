package io.github.xiaocan.tasks;

import com.alibaba.fastjson2.JSON;
import io.github.xiaocan.model.StoreExtNotifyConfig;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StoreScheduleProfileVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.SptService;
import io.github.xiaocan.service.StoreScheduleAnalysisService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 放单预测推送定时任务。
 * <p>
 * {@link StoreScheduleAnalysisService} 早已能从库存快照算出门店的预测放单时段
 * （predictedTimes，15 分钟窗口）与抢单难度，但此前只有前端被动展示，没有任务消费。
 * 本任务在预测放单时刻前 N 分钟，向「指定门店监控」的属主推送一条放单预告。
 * <p>
 * 设计取舍：
 * <ul>
 *   <li>只服务 STORE_ACTIVITY（指定门店）配置——用户明确表达了"盯这家店"的意愿，
 *       且该配置携带确定的 uniqId；关键字/叠加类监控没有明确的门店主体，不适合预测推送。</li>
 *   <li>只对小蚕满减门店生效——预测模型的数据源是库存快照，而快照只在拉小蚕池时落库，
 *       歪麦/晓晓门店没有足够的连续观测数据。</li>
 *   <li>画像按 uniqId 缓存 30 分钟：库存快照的粒度是分钟级，没有必要每分钟重算一遍。</li>
 *   <li>当日去重用内存表：重启丢失的最坏结果是重复一条预告，可接受；
 *       不落库是为了不给 store_pushed_history 引入非活动类型的脏数据。</li>
 * </ul>
 */
@Slf4j
@Component
public class RestockPredictTask {

    /** 预测窗口的兜底容差：任务打盹超过窗口也会在窗口结束后 5 分钟内补推一次 */
    private static final int AFTER_WINDOW_MINUTES = 5;

    private static final long PROFILE_CACHE_TTL_MS = 30 * 60_000L;

    private static final DateTimeFormatter SLOT_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    @Resource
    private MonitoryConfigService monitoryConfigService;
    @Resource
    private io.github.xiaocan.mapper.FavoriteStoreMapper favoriteStoreMapper;
    @Resource
    private StoreScheduleAnalysisService storeScheduleAnalysisService;
    @Resource
    private LocationService locationService;
    @Resource
    private UserService userService;
    @Resource
    private SptService sptService;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;

    private record Target(String shop, Long location, Integer user) {}
    private record ProfileKey(Target target, Integer city) {}
    private final Map<ProfileKey, ProfileCacheEntry> profileCache = new ConcurrentHashMap<>();

    /** 当日已推送去重表：configId|slot -> 已推送日期 */
    private final Map<String, LocalDate> remindedToday = new ConcurrentHashMap<>();

    private record ProfileCacheEntry(StoreScheduleProfileVO profile, long fetchedAt) {
        boolean fresh() {
            return System.currentTimeMillis() - fetchedAt < PROFILE_CACHE_TTL_MS;
        }
    }

    /**
     * 每分钟第 30 秒触发：与其他每分钟任务（第 0 秒）错峰，避开它们的拉池高峰。
     */
    @Scheduled(cron = "30 * * * * ?")
    public void start() {
        try {
            // 预测提醒与监控的执行计划（cron/间隔）无关，因此查全部启用配置，而非 listWithoutCron
            List<MonitorConfigEntity> configs = monitoryConfigService.lambdaQuery()
                    .eq(MonitorConfigEntity::getType, MonitorTypeEnums.STORE_ACTIVITY)
                    .eq(MonitorConfigEntity::getStatus, MonitorConfigStatusEnums.ENABLE)
                    .list();
            // 监控属主之外，收藏了该店的用户同样收到预告（收藏 = 盯店意愿，2026-09-30 收藏护航）
            var targets = new java.util.LinkedHashSet<Target>();
            for (MonitorConfigEntity config : configs) {
                String configUniqId = extractUniqId(config);
                if (StringUtils.isNotBlank(configUniqId) && config.getUserId() != null) {
                    targets.add(new Target(configUniqId,config.getLocationId(),config.getUserId()));
                }
            }
            try {
                List<io.github.xiaocan.model.entity.FavoriteStoreEntity> favs = favoriteStoreMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.xiaocan.model.entity.FavoriteStoreEntity>()
                                .eq(io.github.xiaocan.model.entity.FavoriteStoreEntity::getStoreType, StoreTypeEnum.XC_MANJIAN));
                for (io.github.xiaocan.model.entity.FavoriteStoreEntity fav : favs) {
                    if (StringUtils.isNotBlank(fav.getUniqId()) && fav.getUserId() != null) {
                        targets.add(new Target(fav.getUniqId(),fav.getLocationId(),fav.getUserId()));
                    }
                }
            } catch (Exception e) {
                log.warn("放单预测读取收藏门店失败，本轮仅服务监控配置", e);
            }
            if (targets.isEmpty()) {
                return;
            }
            int pushed = 0;
            profileCache.entrySet().removeIf(e -> !targets.contains(e.getKey().target()) || !e.getValue().fresh());
            for (var target : targets) {
                try {
                    if (target.location()==null) continue;
                    LocationEntity address = locationService.getById(target.location());
                    if (address==null || address.getCityCode()==null || !target.user().equals(address.getUserId())) continue;
                    if (handleUniqId(new ProfileKey(target,address.getCityCode()))) {
                        pushed++;
                    }
                } catch (Exception e) {
                    log.error("放单预测处理失败 uniqId: {}", target.shop(), e);
                }
            }
            if (pushed > 0) {
                log.info("放单预测推送完成，本分钟推送 {} 条", pushed);
            }
        } catch (Exception e) {
            log.error("执行放单预测定时任务异常", e);
        }
    }

    /** 从指定门店监控配置里提取门店 uniqId（非小蚕满减/解析失败/缺失返回 null） */
    private String extractUniqId(MonitorConfigEntity config) {
        if (config.getStoreType() != null && config.getStoreType() != StoreTypeEnum.XC_MANJIAN) {
            return null;
        }
        if (StringUtils.isBlank(config.getExtConfig())) {
            return null;
        }
        try {
            StoreExtNotifyConfig ext = JSON.parseObject(config.getExtConfig(), StoreExtNotifyConfig.class);
            return ext != null && ext.getStoreInfo() != null ? ext.getStoreInfo().getUniqId() : null;
        } catch (Exception e) {
            log.warn("放单预测解析 extConfig 失败 configId: {}", config.getId());
            return null;
        }
    }

    /**
     * 对一家门店执行放单预告：窗口命中时推送给全部目标用户（监控属主 + 收藏者，已去重）。
     *
     * @return 是否发生了推送
     */
    private boolean handleUniqId(ProfileKey key) {
        String uniqId = key.target().shop();
        StoreScheduleProfileVO profile = getProfile(key);
        // 少于 3 次历史放单的画像噪声太大，推了反而误导
        if (profile == null || profile.getPredictedTimes() == null
                || profile.getPredictedTimes().isEmpty()
                || profile.getTotalRestockCount() == null
                || profile.getTotalRestockCount() < 3) {
            return false;
        }

        LocalDateTime now = LocalDateTime.now();
        int advance = profile.getRecommendAdvanceNoticeMinutes() != null
                && profile.getRecommendAdvanceNoticeMinutes() > 0
                ? profile.getRecommendAdvanceNoticeMinutes() : 5;

        for (String slot : profile.getPredictedTimes()) {
            LocalDateTime target;
            try {
                target = LocalDateTime.of(now.toLocalDate(), LocalTime.parse(slot, SLOT_FORMATTER));
            } catch (Exception e) {
                continue;
            }
            if (now.isBefore(target.minusMinutes(advance)) || now.isAfter(target.plusMinutes(AFTER_WINDOW_MINUTES))) {
                continue;
            }
            LocalDate today = now.toLocalDate();
            var userId = key.target().user();
            String dedupeKey = userId + "|" + uniqId + "|" + slot;
            if (Objects.equals(remindedToday.get(dedupeKey), today)) return false;
            push(userId, profile, uniqId, slot);
            remindedToday.put(dedupeKey, today);
            remindedToday.values().removeIf(d -> !today.equals(d));
            return true;
        }
        return false;
    }

    private StoreScheduleProfileVO getProfile(ProfileKey key) {
        ProfileCacheEntry entry = profileCache.get(key);
        if (entry != null && entry.fresh()) {
            return entry.profile();
        }
        var scope = new io.github.xiaocan.model.InventoryScope(key.target().location(),key.city(),StoreTypeEnum.XC_MANJIAN);
        StoreScheduleProfileVO profile = storeScheduleAnalysisService.analyzeScheduleProfile(key.target().shop(),7,scope);
        profileCache.put(key,new ProfileCacheEntry(profile,System.currentTimeMillis()));
        return profile;
    }

    private void push(Integer userId, StoreScheduleProfileVO profile, String uniqId, String slot) {
        UserEntity user = userService.getById(userId);
        if (user == null) {
            log.warn("放单预测推送跳过：用户不存在 userId: {}", userId);
            return;
        }
        String spt = StringUtils.isNotBlank(user.getSpt()) ? user.getSpt() : SptService.PLACEHOLDER_SPT;
        String storeName = profile.getStoreName();
        String summary = "⏰ " + storeName + " 预测 " + slot + " 前后放单";

        StringBuilder body = new StringBuilder();
        body.append("<div style=\"border:1px solid #e5e7eb;border-radius:12px;padding:16px;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;\">");
        body.append("<div style=\"font-size:16px;font-weight:700;color:#1d1d1f;margin-bottom:8px;\">⏰ ").append("放单预测提醒</div>");
        body.append("<div style=\"font-size:14px;color:#1d1d1f;line-height:1.8;\">");
        body.append("<b>").append(storeName).append("</b><br/>");
        body.append("预测放单时段：<b>").append(slot).append("</b> 前后（建议提前 ").append(
                profile.getRecommendAdvanceNoticeMinutes() == null ? 5 : profile.getRecommendAdvanceNoticeMinutes()).append(" 分钟准备）<br/>");
        body.append("近 7 天观测到放单 ").append(profile.getTotalRestockCount()).append(" 次");
        if (profile.getDifficultyDesc() != null) {
            body.append("，").append(profile.getDifficultyDesc());
        }
        body.append("</div>");
        body.append("<div style=\"margin-top:10px;font-size:12px;color:#86868b;\">预测基于近 7 天库存快照，仅供参考；请以监控实际命中推送为准。</div>");
        body.append("</div>");

        if (!SptService.isBound(spt)) {
            String reason = "用户未绑定微信推送令牌（spt=" + spt + "），放单预测无法送达";
            log.warn("放单预测推送跳过 userId: {}, 原因: {}", userId, reason);
            Long recordId = messageBatchRecordService.recordBatch(user.getId(), "", spt);
            messageBatchRecordService.markSendResult(recordId, false, reason);
            return;
        }

        Long recordId = messageBatchRecordService.recordBatch(user.getId(), "", spt);
        try {
            sptService.sendMessage(spt, body.toString(), summary);
            messageBatchRecordService.markSendResult(recordId, true, null);
            log.info("放单预测已推送 userId: {}, 门店: {}, 预测时段: {}", userId, storeName, slot);
        } catch (Exception e) {
            messageBatchRecordService.markSendResult(recordId, false, e.getMessage());
            throw e;
        }
    }
}
