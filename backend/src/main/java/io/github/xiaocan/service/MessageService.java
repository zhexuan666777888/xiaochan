package io.github.xiaocan.service;

import io.github.xiaocan.config.SystemConfig;
import io.github.xiaocan.constant.StorePlatformEnum;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 消息发送服务
 * <p>
 * 将消息暂存缓冲区，延迟1分钟后按 spt + MonitorTypeEnums 分组合并发送。
 * 同一分组内多个消息会合并为一条消息，消息体中包含地址信息。
 *
 * @author wangxiaodong
 */
@Slf4j
@Service
public class MessageService {

    @Resource
    private UserService userService;
    @Resource
    private SptService sptService;
    @Resource
    private SystemConfig systemConfig;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;
    @Resource
    private LocationService locationService;

    /**
     * 延迟发送时间（秒）
     */
    private static final long DELAY_SECONDS = 60;

    /**
     * 消息缓冲区，key = spt + ":" + monitorType
     */
    private final ConcurrentHashMap<String, MessageBatch> pendingBatches = new ConcurrentHashMap<>();

    /**
     * 延迟调度器
     */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "message-flush");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    /**
     * 令牌类敏感值打日志前截断：只保留前 4 位，避免完整 spt/token 进日志文件。
     */
    private static String mask(String secret) {
        if (secret == null || secret.isEmpty()) {
            return String.valueOf(secret);
        }
        return secret.substring(0, Math.min(4, secret.length())) + "***";
    }

    /**
     * 卡片模板（与 MessageService 中一致）
     */
    public static final String DEFAULT_BODY_TEMPLATE =
            """
            <div style="border:1px solid #e5e7eb;border-radius:12px;overflow:hidden;margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;">
              <div style="height:4px;background:linear-gradient(90deg,#4f6ef7,#a78bfa,#f472b6);"></div>
              <div style="padding:16px;">
                <table cellspacing="0" cellpadding="0" border="0" style="border-collapse:collapse;margin-bottom:12px;"><tr>
                  <td style="vertical-align:top;padding:0;padding-right:12px;">
                    <img src="${图标}" width="48" height="48" style="display:block !important;max-width:48px !important;width:48px !important;height:48px !important;margin:0 !important;border-radius:8px !important;object-fit:cover !important;" />
                  </td>
                  <td style="vertical-align:top;padding:0;">
                    <div style="font-size:16px;font-weight:700;color:#1a1a2e;margin-bottom:6px;line-height:1.4;">${店铺}</div>
                    <div>
                      <span style="display:inline-block;font-size:11px;color:#856404;background:#fff3cd;border-radius:999px;padding:2px 8px;">${平台}</span>
                      <span style="display:inline-block;font-size:11px;color:#7c3aed;background:#f3e8ff;border-radius:999px;padding:2px 8px;margin-left:4px;">${门店类型}</span>
                      <span style="display:inline-block;font-size:11px;color:#9ca3af;margin-left:6px;">📍 ${距离} · ${地址}</span>
                    </div>
                  </td>
                </tr></table>
                <div style="border-top:1px solid #f3f4f6;padding-top:10px;margin-bottom:8px;">
                  <span style="display:inline-block;font-size:12px;color:#92400e;background:#fef3c7;border-radius:999px;padding:3px 8px;white-space:nowrap;">🏷️ ${规则}</span>
                  <span style="display:inline-block;font-size:12px;color:#6b7280;background:#f3f4f6;border-radius:999px;padding:3px 8px;margin-left:4px;white-space:nowrap;">🕐 ${开始时间}-${结束时间}</span>
                  <span style="display:inline-block;font-size:12px;color:#166534;background:#dcfce7;border-radius:999px;padding:3px 8px;margin-left:4px;white-space:nowrap;">📦 ${库存}</span>
                  <span style="display:inline-block;font-size:12px;color:#6b7280;background:#f3f4f6;border-radius:999px;padding:3px 8px;margin-left:4px;white-space:nowrap;">📝 ${评价条件}</span>
                </div>
              </div>
            </div>
            """;
    String IFRAME_BODY = """
                <iframe src="${WEB_URL}/s/${TOKEN}/${MSG_ID}" width="100%" height="1000px" frameborder="0" allowfullscreen></iframe>
                """;
    /**
     * 合并发送时的 summary 模板
     */
    private static final String MERGED_SUMMARY_TEMPLATE = "${类型}共有${数量}个新返现活动";

    /**
     * 将消息加入缓冲队列，延迟1分钟后按 spt + MonitorTypeEnums 分组合并发送。
     *
     * @param notifyConfig   监控配置
     * @param storeInfos     满足条件的门店列表
     * @param locationEntity 位置信息
     * @param batchId        推送批次ID
     */
    public void queueMessage(MonitorConfigEntity notifyConfig, List<StoreInfo> storeInfos, LocationEntity locationEntity, String batchId) {
        // 收件人必须是「监控配置的属主」，不是「地址的属主」。
        // 旧实现取 locationEntity.getUserId()：配置属主与地址属主不同时（A 用 B 的地址建监控），
        // 通知会发到 B 的微信，A 永远收不到，而且日志上看一切正常。
        // MonitoryConfigServiceImpl.addUpdateConfig 并不校验 locationId 的归属，所以这种
        // 错配在真实使用中是可能出现的。
        Integer ownerId = notifyConfig != null && notifyConfig.getUserId() != null
                ? notifyConfig.getUserId()
                : (locationEntity == null ? null : locationEntity.getUserId());
        UserEntity userEntity = ownerId == null ? null : userService.getById(ownerId);
        if (userEntity == null) {
            log.error("用户不存在，跳过消息入队 userId:{}", ownerId);
            return;
        }
        if (locationEntity != null && locationEntity.getUserId() != null
                && !locationEntity.getUserId().equals(ownerId)) {
            log.warn("监控配置属主({})与地址属主({})不一致，按配置属主推送 configId:{}",
                    ownerId, locationEntity.getUserId(), notifyConfig.getId());
        }
        String spt = StringUtils.hasText(userEntity.getSpt()) ? userEntity.getSpt() : SptService.PLACEHOLDER_SPT;
        // 未绑定时不提前 return：仍要正常入队、落库并记录"发送失败+原因"，
        // 这样"通知历史"上能直接看到为什么微信没收到，而不是像旧实现那样只在日志里悄悄失败。
        if (!SptService.isBound(spt)) {
            log.error("当前用户未绑定可用的微信推送令牌（spt={}），本次通知无法送达微信。"
                    + "请用微信扫码获取以 SPT_ 开头的令牌后重新绑定（UID_ 开头的用户ID不适用于极简推送）。userId:{}",
                    mask(spt), ownerId);
        }
        String token = userEntity.getToken();
        MonitorTypeEnums monitorType = notifyConfig.getType();
        Long locId = locationEntity != null && locationEntity.getId() != null ? locationEntity.getId() : 0L;
        String batchKey = spt + ":" + monitorType.name() + ":" + locId;

        // 构建当前批次的消息内容
        List<String> parts = storeInfos.stream()
                .map(storeInfo -> buildStoreMessage(storeInfo, locationEntity))
                .collect(Collectors.toCollection(ArrayList::new));
        int count = storeInfos.size();

        boolean shouldSchedule;
        MessageBatch batch;
        synchronized (pendingBatches) {
            batch = pendingBatches.get(batchKey);
            if (batch == null) {
                batch = new MessageBatch(spt, monitorType, ownerId, token);
                // 入队即落库（success 暂为 null = 待发送）。
                // 旧实现是 flush 时才建记录，一旦进程在 60s 合并窗口内退出，
                // 这批通知既发不出去、也查不到，用户只觉得"通知莫名其妙少了"。
                // 记账失败（例如自增计数器错位）绝不能连带把通知也吞掉，因此单独兜住异常。
                try {
                    batch.msgId = messageBatchRecordService.recordBatch(batch.userId, String.valueOf(batchId), spt);
                } catch (Exception e) {
                    log.error("创建消息批次记录失败，仍会照常发送通知 batchId:{}", batchId, e);
                }
                pendingBatches.put(batchKey, batch);
                shouldSchedule = true;
            } else {
                shouldSchedule = false;
            }
            batch.add(parts, count, batchId);
            // 同窗口内不断有批次并入，同步刷新记录上的批次ID，便于重启后精确恢复
            if (!shouldSchedule && batch.msgId != null) {
                try {
                    messageBatchRecordService.updateBatchIds(batch.msgId, String.join(",", batch.batchIds));
                } catch (Exception e) {
                    log.warn("更新消息批次ID失败 msgId:{}", batch.msgId, e);
                }
            }
        }

        if (shouldSchedule) {
            // ScheduledExecutorService 对任务抛出的非预期异常会静默吞掉（无任何日志），
            // 这里必须兜住：批次记录已落库，失败后重启仍可由 resendPendingBatch 补发。
            scheduleFlush(batchKey, batch);
        } else if (batch.flushFuture != null) {
            // 有新批次并入时把发送时间往后推，让"合并窗口"始终是完整的 DELAY_SECONDS。
            // 旧实现只在首次入队时定一次时，后续并入的批次跟着第一个 timer 走，
            // 实际窗口在 0~60s 之间浮动：第 59 秒并入的通知几乎立刻被发出，
            // 抢单类提醒因此既可能比预期早一分钟，也可能把本可合并的通知拆成两条。
            scheduleFlush(batchKey, batch);
            log.debug("合并窗口顺延 batchKey:{}，{}s 后发送", batchKey, DELAY_SECONDS);
        }
    }

    /**
     * 为批次安排一次延迟发送，并让同批次已排队的旧任务作废。
     * <p>
     * 用批次内的 {@code generation} 令牌判定"我是否仍是最新的一次安排"：
     * 旧任务被唤醒时若发现自己不是最新一代就直接退出，不会造成重复发送。
     */
    private void scheduleFlush(String batchKey, MessageBatch batch) {
        final long myGeneration = ++batch.generation;
        ScheduledFuture<?> old = batch.flushFuture;
        if (old != null) {
            old.cancel(false);
        }
        batch.flushFuture = scheduler.schedule(() -> {
            try {
                if (batch.generation != myGeneration) {
                    // 已被更新的一次安排取代
                    return;
                }
                flushBatch(batchKey);
            } catch (Exception e) {
                log.error("flushBatch 异常，该批通知待重启后补发", e);
            }
        }, DELAY_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * 刷新指定分组的缓冲消息，合并后发送
     */
    private void flushBatch(String batchKey) {
        MessageBatch batch;
        synchronized (pendingBatches) {
            batch = pendingBatches.remove(batchKey);
        }
        if (batch == null || batch.isEmpty()) {
            return;
        }
        String batchIds = String.join(",", batch.batchIds);
        Long msgId = batch.msgId;
        if (msgId != null) {
            try {
                messageBatchRecordService.updateBatchIds(msgId, batchIds);
            } catch (Exception e) {
                log.warn("更新消息批次ID失败 msgId:{}", msgId, e);
            }
        } else {
            // 兜底：入队时建记录失败（正常流程已在入队时建好）
            try {
                msgId = messageBatchRecordService.recordBatch(batch.userId, batchIds, batch.spt);
            } catch (Exception e) {
                log.error("创建消息批次记录失败，仍继续发送通知 batchIds:{}", batchIds, e);
            }
        }
        deliver(msgId, batch.userId, batch.spt, batch.token, batch.monitorType,
                batch.messageParts, batch.storeCount);
    }

    /**
     * 组装并发送一批通知；无论成功还是失败，都把结果回填到批次记录。
     * <p>
     * 抽出来是为了让「正常 flush」与「重启后补发」走完全相同的发送与记账逻辑。
     */
    private void deliver(Long msgId, Integer userId, String spt, String token,
                         MonitorTypeEnums monitorType, List<String> messageParts, int storeCount) {
        String body;
        String targetUrl = null;
        // msgId 为 null 说明记账失败；此时不拼跳转链接（否则链接里会出现字面量 "null"），
        // 退化为纯卡片内容，保证通知本身照常送达。
        if (msgId != null && StringUtils.hasText(systemConfig.getWebUrl())) {
            String cleanWebUrl = systemConfig.getWebUrl().replaceAll("/+$", "");
            targetUrl = cleanWebUrl + "/s/" + token + "/" + msgId;
            log.info("使用带跳转链接方式发送消息 msgId:{} webUrl:{} url:{}", msgId, cleanWebUrl, targetUrl);
            body = "<div style=\"text-align:center;padding:12px 0 16px 0;\">"
                    + "<a href=\"" + targetUrl + "\" target=\"_blank\" style=\"display:inline-block;padding:10px 24px;background:#4f6ef7;color:#ffffff;text-decoration:none;border-radius:24px;font-size:14px;font-weight:600;box-shadow:0 2px 8px rgba(79,110,247,0.3);\">👉 点击进入网页版查看详情 & 领券</a>"
                    + "</div>"
                    + IFRAME_BODY.replace("${WEB_URL}", cleanWebUrl)
                    .replace("${TOKEN}", token)
                    .replace("${MSG_ID}", String.valueOf(msgId));
        } else {
            body = String.join("<br/><br/>", messageParts);
        }

        String summary = MERGED_SUMMARY_TEMPLATE
                .replace("${类型}", monitorType == null ? "返现活动" : monitorType.getDescription())
                .replace("${数量}", String.valueOf(storeCount));

        // 未绑定令牌时不要白调推送接口，但仍要把"失败+原因"回填到批次记录里
        if (!SptService.isBound(spt)) {
            String reason = "未绑定微信推送令牌（当前 spt=" + mask(spt) + "）。"
                    + "请在页面右上角用微信扫码获取以 SPT_ 开头的令牌并完成绑定；UID_ 开头的用户ID不能用于极简推送。";
            log.error("跳过微信推送 userId:{}, msgId:{}, 原因: {}", userId, msgId, reason);
            messageBatchRecordService.markSendResult(msgId, false, reason);
            return;
        }

        boolean success = false;
        String errorMsg = null;
        try {
            log.info("批量发送消息 spt:{}, monitorType:{}, 共{}个门店", mask(spt), monitorType, storeCount);
            sptService.sendMessage(spt, body, summary, targetUrl);
            success = true;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            log.error("批量发送消息失败 spt:{}, monitorType:{}, msgId:{}", mask(spt), monitorType, msgId, e);
        }
        // 关键：把推送结果落库。旧实现只打日志，导致"通知历史有数据"被误读为"推送成功"。
        messageBatchRecordService.markSendResult(msgId, success, errorMsg);
        if (!success) {
            log.error("微信推送未送达 userId:{}, msgId:{}, 原因: {}", userId, msgId, errorMsg);
        }
    }

    /**
     * 补发一条"待发送"（success 为 null）的批次记录。
     * <p>
     * 消息缓冲区在内存里，进程退出时未到 60s 合并窗口的通知会丢失。这里用批次记录关联的
     * {@code store_pushed_history} 明细把内容重建出来补发，避免"重启后通知凭空少了"。
     *
     * @return 是否补发成功
     */
    public boolean resendPendingBatch(MessageBatchRecordEntity record) {
        if (record == null || record.getId() == null) {
            return false;
        }
        if (!StringUtils.hasText(record.getBatchIds())) {
            messageBatchRecordService.markSendResult(record.getId(), false,
                    "服务重启时该批通知尚未发出，且记录中没有门店批次ID，无法恢复内容");
            return false;
        }
        try {
            List<String> batchIdList = java.util.Arrays.stream(record.getBatchIds().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            List<io.github.xiaocan.model.entity.StorePushedHistoryEntity> histories =
                    batchIdList.isEmpty() ? java.util.Collections.emptyList()
                            : storePushedHistoryService.lambdaQuery()
                            .in(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getBatchId, batchIdList)
                            .orderByDesc(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getId)
                            .list();
            if (histories.isEmpty()) {
                messageBatchRecordService.markSendResult(record.getId(), false,
                        "服务重启时该批通知尚未发出，且推送明细已不存在，无法恢复内容");
                return false;
            }

            LocationEntity location = histories.get(0).getLocationId() == null
                    ? null : locationService.getById(histories.get(0).getLocationId());
            if (location == null) {
                location = new LocationEntity();
                location.setName("未知地址");
            }

            List<String> parts = new ArrayList<>();
            for (io.github.xiaocan.model.entity.StorePushedHistoryEntity h : histories) {
                StoreInfo s = new StoreInfo();
                org.springframework.beans.BeanUtils.copyProperties(h, s);
                // 历史行里的 start_time 可能是早期版本写入的范围串（"10:00-23:59"），
                // 直接塞进卡片会显示成"10:00-23:59-10:00-23:59"。这里统一拆回单值。
                String[] range = io.github.xiaocan.util.StackRebateCalculator.splitTimeRange(h.getStartTime());
                if (!"全天".equals(range[0])) {
                    s.setStartTime(range[0]);
                    s.setEndTime(range[1]);
                }
                parts.add(buildStoreMessage(s, h.getLocationId() != null ? locationService.getById(h.getLocationId()) : location));
            }

            UserEntity owner = userService.getById(record.getUserId());
            String token = owner == null ? null : owner.getToken();
            MonitorTypeEnums monitorType = histories.get(0).getNotifyType();

            log.info("补发重启时未发出的通知 msgId:{}, 门店数:{}, spt:{}",
                    record.getId(), histories.size(), mask(record.getSpt()));
            deliver(record.getId(), record.getUserId(), record.getSpt(), token, monitorType,
                    parts, histories.size());
            return true;
        } catch (Exception e) {
            log.error("补发待发送通知失败 msgId:{}", record.getId(), e);
            messageBatchRecordService.markSendResult(record.getId(), false, "补发异常: " + e.getMessage());
            return false;
        }
    }

    /**
     * 构建单个门店的消息内容。
     * <p>
     * 所有替换值必须经过 {@link #nvl}：{@code String.replace} 的替换参数为 null 时直接 NPE，
     * 一条脏数据（如历史行 start_time 为 NULL）会拖垮整批通知。
     */
    private String buildStoreMessage(StoreInfo storeInfo, LocationEntity locationEntity) {
        String rebateConditionText = storeInfo.getRebateConditionStr() == null ? "未知" : storeInfo.getRebateConditionStr();
        String storeTypeText = storeInfo.getStoreTypeEnum() == null ? "未知" : storeInfo.getStoreTypeEnum().getDescription();
        String iconUrl = storeInfo.getIcon() == null ? "" : storeInfo.getIcon();
        return DEFAULT_BODY_TEMPLATE
                .replace("${图标}", iconUrl)
                .replace("${地址}", nvl(locationEntity == null ? null : locationEntity.getName()))
                .replace("${平台}", StorePlatformEnum.getByType(storeInfo.getType()).name)
                .replace("${门店类型}", storeTypeText)
                .replace("${店铺}", nvl(storeInfo.getName()))
                .replace("${开始时间}", nvl(storeInfo.getStartTime()))
                .replace("${结束时间}", nvl(storeInfo.getEndTime()))
                .replace("${距离}", storeInfo.getDistanceStr() == null ? "未知" : storeInfo.getDistanceStr())
                .replace("${库存}", storeInfo.getLeftNumber() == null ? "剩余未知" : "剩余 " + storeInfo.getLeftNumber())
                .replace("${规则}", buildRuleText(storeInfo))
                .replace("${评价条件}", rebateConditionText);
    }

    private static String nvl(String v) {
        return v == null ? "未知" : v;
    }


    /**
     * 构建返现规则文案，兼容满减、百分比返现（美团赏金）及叠加套利免单
     */
    private String buildRuleText(StoreInfo storeInfo) {
        if (storeInfo.getPrice() != null && storeInfo.getRebatePrice() != null && storeInfo.getRebateRatio() != null) {
            // 叠加套利
            BigDecimal netCost = storeInfo.getPrice().subtract(storeInfo.getRebatePrice());
            if (netCost.compareTo(BigDecimal.ZERO) <= 0) {
                BigDecimal profit = netCost.abs();
                return profit.compareTo(BigDecimal.ZERO) > 0
                        ? "🔥 0元免单倒赚" + profit.stripTrailingZeros().toPlainString() + "元 (省" + storeInfo.getRebatePrice().stripTrailingZeros().toPlainString() + "元)"
                        : "🔥 0元免单 (省" + storeInfo.getRebatePrice().stripTrailingZeros().toPlainString() + "元)";
            } else {
                return "✨ 实付仅" + netCost.stripTrailingZeros().toPlainString() + "元 (省" + storeInfo.getRebatePrice().stripTrailingZeros().toPlainString() + "元)";
            }
        }
        if (storeInfo.getRebateRatio() != null) {
            String ruleText = "返" + storeInfo.getRebateRatio().stripTrailingZeros().toPlainString() + "%";
            if (storeInfo.getRebateMax() != null) {
                ruleText += "最高" + storeInfo.getRebateMax().stripTrailingZeros().toPlainString() ;
            }
            return ruleText;
        }
        if (storeInfo.getPrice() != null && storeInfo.getRebatePrice() != null) {
            return "满" + storeInfo.getPrice().stripTrailingZeros().toPlainString() + "返" + storeInfo.getRebatePrice().stripTrailingZeros().toPlainString();
        }
        return "未知";
    }

    /**
     * 消息批次，按 spt + MonitorTypeEnums 分组
     */
    private static class MessageBatch {
        final String spt;
        final MonitorTypeEnums monitorType;
        final Integer userId;
        final List<String> messageParts = new ArrayList<>();
        final Set<String> batchIds = new HashSet<>();
        final String token;
        /** 入队时即创建的批次记录ID（success 暂为 null 表示待发送），用于失败可见与重启补发 */
        Long msgId;
        int storeCount = 0;
        /** 已安排的延迟发送任务；新批次并入时会被取消并被更新的一次取代 */
        ScheduledFuture<?> flushFuture;
        /** 延迟发送的代数令牌：旧代任务被唤醒时发现自己不是最新代就直接退出 */
        long generation = 0;

        MessageBatch(String spt, MonitorTypeEnums monitorType, Integer userId,String token) {
            this.spt = spt;
            this.monitorType = monitorType;
            this.userId = userId;
            this.token = token;
        }

        void add(List<String> parts, int count, String batchId) {
            messageParts.addAll(parts);
            storeCount += count;
            if (batchId != null) {
                batchIds.add(batchId);
            }
        }

        boolean isEmpty() {
            return messageParts.isEmpty();
        }
    }
}
