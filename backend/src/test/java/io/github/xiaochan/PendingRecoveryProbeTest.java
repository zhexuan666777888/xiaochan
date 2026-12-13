package io.github.xiaochan;

import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.MessageService;
import io.github.xiaocan.service.StorePushedHistoryService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 验证「服务重启时未到 60s 合并窗口的通知不会凭空消失」。
 * <p>
 * 恢复逻辑 = PendingMessageRecovery 启动时做的同一件事：找出 success 仍为 null 的批次记录，
 * 用其关联的 store_pushed_history 明细重建内容补发；无法恢复的也必须被标记失败并写明原因。
 */
@Disabled("会写库并触发真实推送尝试，按需手动运行")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {"spring.task.scheduling.enabled=false"})
class PendingRecoveryProbeTest {

    @Resource
    private MessageService messageService;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_recoveryprobe.txt"), true, StandardCharsets.UTF_8);

        // 找一个真实存在的推送批次ID，用来模拟"停在合并窗口里的那批通知"
        StorePushedHistoryEntity sample = storePushedHistoryService.lambdaQuery()
                .isNotNull(StorePushedHistoryEntity::getBatchId)
                .orderByDesc(StorePushedHistoryEntity::getId)
                .last("limit 1")
                .one();
        Assertions.assertNotNull(sample, "库里需要有带批次ID的推送历史才能做这个验证");
        String realBatchId = sample.getBatchId();
        log("取样批次ID = " + realBatchId + "（门店：" + sample.getName() + "）");

        // ---------- 1. 入队即落"待发送"记录 ----------
        log("===== 1. 待发送记录 =====");
        Long pendingId = messageBatchRecordService.recordBatch(1, realBatchId, "local_spt");
        MessageBatchRecordEntity pending = messageBatchRecordService.getById(pendingId);
        log("pending: id=" + pending.getId() + ", batchIds=" + pending.getBatchIds()
                + ", spt=" + pending.getSpt() + ", success=" + pending.getSuccess());
        Assertions.assertNull(pending.getSuccess(), "新建记录应为待发送(success=null)");

        List<MessageBatchRecordEntity> found = messageBatchRecordService.findPendingRecords(
                LocalDateTime.now().minusMinutes(30));
        log("近30分钟内待发送记录数 = " + found.size());
        Assertions.assertTrue(found.stream().anyMatch(r -> r.getId().equals(pendingId)),
                "findPendingRecords 必须能捞到这条，否则重启后无从补发");

        // ---------- 2. 重启补发：能用明细重建内容 ----------
        log("===== 2. 补发（可重建内容）=====");
        boolean ok = messageService.resendPendingBatch(pending);
        MessageBatchRecordEntity after = messageBatchRecordService.getById(pendingId);
        log("补发返回 = " + ok + " | 结果: success=" + after.getSuccess() + ", errorMsg=" + after.getErrorMsg());
        Assertions.assertNotNull(after.getSuccess(), "补发后状态不能再停在 null，否则会一直重试");
        Assertions.assertFalse(Boolean.TRUE.equals(after.getSuccess()),
                "当前 spt=local_spt 未绑定，补发应记为失败并写明原因");

        // ---------- 3. 无法恢复的批次也要被标记，而不是永远滞留 ----------
        log("===== 3. 补发（明细已不存在）=====");
        Long orphanId = messageBatchRecordService.recordBatch(1, "not-exist-batch-id", "local_spt");
        MessageBatchRecordEntity orphan = messageBatchRecordService.getById(orphanId);
        boolean ok2 = messageService.resendPendingBatch(orphan);
        MessageBatchRecordEntity orphanAfter = messageBatchRecordService.getById(orphanId);
        log("补发返回 = " + ok2 + " | 结果: success=" + orphanAfter.getSuccess()
                + ", errorMsg=" + orphanAfter.getErrorMsg());
        Assertions.assertFalse(ok2);
        Assertions.assertNotNull(orphanAfter.getErrorMsg());

        // ---------- 4. 补发后不再滞留 ----------
        log("===== 4. 复核待发送队列 =====");
        List<MessageBatchRecordEntity> left = messageBatchRecordService.findPendingRecords(
                LocalDateTime.now().minusMinutes(30));
        log("剩余待发送记录数 = " + left.size() + "（这些是测试外真实滞留的记录，首次启动时会被补发）");
        Assertions.assertTrue(left.stream().noneMatch(r -> r.getId().equals(pendingId)));
        Assertions.assertTrue(left.stream().noneMatch(r -> r.getId().equals(orphanId)));

        log("### 结论：重启时未发出的通知可以被恢复补发；恢复不了的也会留下明确失败原因，不再静默丢失");
        out.close();
    }
}
