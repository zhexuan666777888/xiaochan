package io.github.xiaochan;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.MessageService;
import io.github.xiaocan.service.SptService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 验证「微信推送收不到」这条链路现在是否可观测。
 * <p>
 * 覆盖三件事：
 * 1) 占位/错误令牌被正确识别为「未绑定」；
 * 2) 推送结果（成功/失败+原因）真的落到 message_batch_record（含 schema 迁移是否生效）；
 * 3) 走完整的 queueMessage -> 60s 后 flush 流程，确认未绑定时会留下明确的失败原因，
 *    而不是像旧实现那样只在日志里静默失败、界面上却显示"有通知记录"。
 */
@Disabled("会真实走 60s 消息合并窗口，按需手动运行")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.task.scheduling.enabled=false"
})
class PushStatusProbeTest {

    @Resource
    private MessageService messageService;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_pushprobe.txt"), true, StandardCharsets.UTF_8);

        // ---------- 1. 令牌识别 ----------
        log("===== 1. SPT 绑定判定 =====");
        log("isBound(null)        = " + SptService.isBound(null));
        log("isBound(\"\")          = " + SptService.isBound(""));
        log("isBound(local_spt)   = " + SptService.isBound("local_spt"));
        log("isBound(UID_xxx)     = " + SptService.isBound("UID_LDutFT7BVlFu203u3mG"));
        log("isBound(SPT_xxx)     = " + SptService.isBound("SPT_abcdefg12345"));
        Assertions.assertFalse(SptService.isBound("local_spt"), "占位值 local_spt 必须判为未绑定");
        Assertions.assertFalse(SptService.isBound("UID_LDutFT7BVlFu203u3mG"), "UID_ 不是极简推送令牌");
        Assertions.assertTrue(SptService.isBound("SPT_abcdefg12345"));

        // ---------- 2. 批次记录 + 结果回填（同时验证 schema 迁移）----------
        log("===== 2. 批次记录与结果回填 =====");
        Long id1 = messageBatchRecordService.recordBatch(1, "batch-ok-test", "SPT_abcdefg12345");
        messageBatchRecordService.markSendResult(id1, true, null);
        MessageBatchRecordEntity ok = messageBatchRecordService.getById(id1);
        log("成功记录: id=" + ok.getId() + ", spt=" + ok.getSpt()
                + ", success=" + ok.getSuccess() + ", errorMsg=" + ok.getErrorMsg());
        Assertions.assertEquals(Boolean.TRUE, ok.getSuccess());
        Assertions.assertNull(ok.getErrorMsg());

        Long id2 = messageBatchRecordService.recordBatch(1, "batch-fail-test", "local_spt");
        messageBatchRecordService.markSendResult(id2, false, "未绑定微信推送令牌（当前 spt=local_spt）");
        MessageBatchRecordEntity fail = messageBatchRecordService.getById(id2);
        log("失败记录: id=" + fail.getId() + ", spt=" + fail.getSpt()
                + ", success=" + fail.getSuccess() + ", errorMsg=" + fail.getErrorMsg());
        Assertions.assertEquals(Boolean.FALSE, fail.getSuccess());
        Assertions.assertNotNull(fail.getErrorMsg(), "失败原因必须落库，否则界面无法解释为什么收不到");

        log("===== 3. 最近一次记录（界面提示数据源）=====");
        MessageBatchRecordEntity last = messageBatchRecordService.getLastRecordForCurrentUser();
        log("last: id=" + (last == null ? null : last.getId())
                + ", success=" + (last == null ? null : last.getSuccess())
                + ", errorMsg=" + (last == null ? null : last.getErrorMsg()));
        Assertions.assertNotNull(last);

        // ---------- 4. 完整链路：入队 -> 60s 后 flush ----------
        log("===== 4. 完整推送链路（等待 65s 消息合并窗口）=====");
        MonitorConfigEntity config = new MonitorConfigEntity();
        config.setId(999999);
        config.setUserId(1);
        config.setType(MonitorTypeEnums.STACK_REBATE);
        config.setLocationId(1L);

        LocationEntity location = new LocationEntity();
        location.setId(1L);
        location.setUserId(1);
        location.setName("嘉利华府庄园");
        location.setAddress("江苏省无锡市惠山区");
        location.setLongitude("120.310853");
        location.setLatitude("31.66395");
        location.setCityCode(321200);

        List<StoreInfo> stores = new ArrayList<>();
        StoreInfo s = new StoreInfo();
        s.setName("这家炒菜巨好吃·炒范（惠山万达店）");
        s.setType(1);
        s.setLeftNumber(3);
        s.setPrice(new BigDecimal("18.00"));
        s.setRebatePrice(new BigDecimal("10.00"));
        s.setStartTime("00:00");
        s.setEndTime("23:59");
        s.setStoreTypeEnum(io.github.xiaocan.model.enums.StoreTypeEnum.XC_MANJIAN);
        stores.add(s);

        messageService.queueMessage(config, stores, location, "batch-e2e-test");
        log("已入队，等待 65s 让 flush 线程执行...");
        Thread.sleep(65_000);

        MessageBatchRecordEntity afterFlush = messageBatchRecordService.getLastRecordForCurrentUser();
        log("flush 后最近记录: id=" + afterFlush.getId()
                + ", spt=" + afterFlush.getSpt()
                + ", success=" + afterFlush.getSuccess()
                + ", errorMsg=" + afterFlush.getErrorMsg()
                + ", batchIds=" + afterFlush.getBatchIds());
        // 这里不能假定"一定失败"：如果用户已经绑定了真实 SPT_ 令牌，这一步就是真发成功。
        // 真正要保证的是「结果必须落库」——失败有失败原因、成功有成功标记，不能停在 null。
        Assertions.assertNotNull(afterFlush.getSuccess(),
                "推送结果必须落库（成功或失败都要有明确结论），不能像旧实现那样只打日志");
        if (Boolean.TRUE.equals(afterFlush.getSuccess())) {
            log("### 结论：已绑定 SPT_ 令牌，微信推送真实发送成功（success=true）");
        } else {
            log("### 结论：未绑定/令牌无效，失败原因已落库：" + afterFlush.getErrorMsg());
        }
        out.close();
    }
}
