package io.github.xiaocan.tasks;

import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.entity.TaskExecHistoryEntity;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.TaskExecHistoryService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 仅清理已有当日备份的原始数据和执行日志。用户配置、推送历史和每日低价汇总保留。 */
@Slf4j
@Component
public class DataRetentionTask {

    private static final int INVENTORY_RETENTION_DAYS = 90;
    @Resource
    private DatabaseBackupTask backup;
    @Resource
    private io.github.xiaocan.service.impl.OfferLedger ledger;
    private java.time.LocalDate completed;

    /** 任务执行历史保留天数 */
    private static final int TASK_EXEC_RETENTION_DAYS = 90;

    @Resource
    private StoreInventoryHistoryService storeInventoryHistoryService;
    @Resource
    private TaskExecHistoryService taskExecHistoryService;

    /** 电脑夜间关机时，启动一分钟后补做一次。 */
    @Scheduled(initialDelay = 60_000)
    public void catchUp() {
        cleanup();
    }
    @Scheduled(cron = "0 40 3 * * ?")
    public synchronized void cleanup() {
        var today = java.time.LocalDate.now();
        if (today.equals(completed)) return;
        try {
            var state = backup.status();
            if (state.backupFailed() || state.lastBackupAt() == null || state.copies() < 1
                    || state.lastBackupAt() < today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()) {
                log.warn("当天备份尚未完成，保留原始历史");
                return;
            }
            LocalDateTime inventoryBefore = LocalDateTime.now().minusDays(INVENTORY_RETENTION_DAYS);
            boolean inventoryRemoved = storeInventoryHistoryService.lambdaUpdate()
                    .lt(StoreInventoryHistoryEntity::getCreateTime, inventoryBefore)
                    .remove();
            log.info("数据保留清理: store_inventory_history 早于 {} 的记录{}", inventoryBefore,
                    inventoryRemoved ? "已清理" : "无需清理");

            LocalDateTime execBefore = LocalDateTime.now().minusDays(TASK_EXEC_RETENTION_DAYS);
            boolean execRemoved = taskExecHistoryService.lambdaUpdate()
                    .lt(TaskExecHistoryEntity::getStartTime, execBefore)
                    .remove();
            log.info("数据保留清理: task_exec_history 早于 {} 的记录{}", execBefore,
                    execRemoved ? "已清理" : "无需清理");
            ledger.clean(System.currentTimeMillis());
            completed = today;
        } catch (Exception e) {
            log.error("数据保留清理异常", e);
        }
    }
}
