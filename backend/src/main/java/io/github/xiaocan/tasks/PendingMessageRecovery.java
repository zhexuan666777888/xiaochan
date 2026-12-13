package io.github.xiaocan.tasks;

import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.MessageService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 启动时补发"待发送"通知。
 * <p>
 * 背景：通知不是即时发出的，`MessageService` 会先按 {@code spt + 监控类型} 在<b>内存</b>里
 * 缓冲 {@code DELAY_SECONDS}（60s）做合并，再统一推送。因此如果进程在合并窗口内退出/重启，
 * 这批通知既不会发出、旧实现里连批次记录都不会建 —— 表现为"重启之后通知莫名其妙少了一批"，
 * 而且完全查不到。
 * <p>
 * 现在入队时就会落一条 {@code success = null} 的批次记录，本组件在启动时把这些滞留记录
 * 用其关联的 {@code store_pushed_history} 明细重建内容补发出去；确实无法恢复的也会被标记
 * 为失败并写明原因，保证"要么送到，要么看得见"。
 */
@Slf4j
@Component
public class PendingMessageRecovery {

    /**
     * 只补发最近这段时间内的待发通知。
     * 更早的通知对应的活动早已过期，重发只会变成打扰。
     */
    private static final int RECOVER_WINDOW_MINUTES = 30;

    /**
     * 超过这个时长仍是 success=null 的记录，视为"永远不会再补发"，直接标记为失败。
     * <p>
     * 旧实现只处理 30 分钟窗口内的滞留记录，窗口外的记录会永久停在 null：
     * 既不发送、也不失败，前端/统计口径上就是一批"悬空"的通知。
     * 实测库里最早一条 success=null 已停留 2026-09-21 ~ 至今。
     */
    private static final int ABANDON_AFTER_HOURS = 24;

    @Resource
    private MessageBatchRecordService messageBatchRecordService;

    @Resource
    private MessageService messageService;

    @EventListener(ApplicationReadyEvent.class)
    public void recoverPendingMessages() {
        try {
            LocalDateTime since = LocalDateTime.now().minusMinutes(RECOVER_WINDOW_MINUTES);
            List<MessageBatchRecordEntity> pending = messageBatchRecordService.findPendingRecords(since);
            if (pending == null || pending.isEmpty()) {
                cleanupAbandoned();
                return;
            }
            log.warn("检测到 {} 条「待发送」通知（通常是上次服务退出时未到 {}s 合并窗口而滞留），开始补发",
                    pending.size(), 60);
            int ok = 0;
            int fail = 0;
            for (MessageBatchRecordEntity record : pending) {
                if (messageService.resendPendingBatch(record)) {
                    ok++;
                } else {
                    fail++;
                }
            }
            log.warn("待发送通知补发完成: 成功 {} 条, 失败 {} 条", ok, fail);
            cleanupAbandoned();
        } catch (Exception e) {
            log.error("补发待发送通知异常", e);
        }
    }

    /**
     * 把超过 {@link #ABANDON_AFTER_HOURS} 仍为 null 的记录收敛成失败，
     * 避免它们永远以"待发送"状态悬空。
     */
    private void cleanupAbandoned() {
        try {
            LocalDateTime threshold = LocalDateTime.now().minusHours(ABANDON_AFTER_HOURS);
            List<MessageBatchRecordEntity> abandoned = messageBatchRecordService.findPendingRecords(null);
            if (abandoned == null || abandoned.isEmpty()) {
                return;
            }
            int closed = 0;
            for (MessageBatchRecordEntity record : abandoned) {
                if (record.getCreateTime() != null && record.getCreateTime().isBefore(threshold)) {
                    messageBatchRecordService.markSendResult(record.getId(), false,
                            "滞留超过 " + ABANDON_AFTER_HOURS + " 小时未发送（进程可能多次重启或补发窗口已过），"
                                    + "已自动归档为失败，可在通知历史中查看");
                    closed++;
                }
            }
            if (closed > 0) {
                log.warn("已将 {} 条超过 {} 小时仍未发送的通知归档为失败（避免 success=null 永久悬空）",
                        closed, ABANDON_AFTER_HOURS);
            }
        } catch (Exception e) {
            log.error("归档超时待发送通知失败", e);
        }
    }
}
