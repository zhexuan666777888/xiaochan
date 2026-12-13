package io.github.xiaochan;

import io.github.xiaocan.controller.NotifyHistoryController;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.PushStatusVO;
import io.github.xiaocan.model.vo.PushTestResultVO;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * 端到端验证「推送自检」接口。
 * <p>
 * 关键点：必须构造真实的请求上下文（带 token 头），否则
 * {@code userService.getByCurrentRequest()} 会落到内置占位用户（spt=local_spt），
 * 测出来的就不是真实用户的通道。
 * <p>
 * ⚠️ 该测试会<b>真实发送一条微信消息</b>，默认禁用，按需手动运行。
 */
@Disabled("会真实向当前绑定用户发送一条微信测试消息，按需手动运行")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {"spring.task.scheduling.enabled=false"})
class PushTestEndpointProbeTest {

    @Resource
    private NotifyHistoryController notifyHistoryController;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;
    @Resource
    private UserService userService;

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_pushtest.txt"), true, StandardCharsets.UTF_8);

        // 用库里真实用户的 token 构造请求上下文，模拟浏览器带 token 头访问
        UserEntity dbUser = userService.getById(1);
        Assertions.assertNotNull(dbUser, "库里应存在 id=1 的用户");
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("token", dbUser.getToken());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        log("已构造请求上下文 token=" + dbUser.getToken());

        try {
            log("");
            log("===== 1. 自检前：推送状态 =====");
            PushStatusVO st = notifyHistoryController.pushStatus().getData();
            log("bound=" + st.getBound() + ", maskedSpt=" + st.getMaskedSpt());
            log("最近一次: success=" + st.getLastSuccess() + ", errorMsg=" + st.getLastErrorMsg());

            log("");
            log("===== 2. 调用自检接口（会真实发一条微信消息）=====");
            PushTestResultVO data = notifyHistoryController.testPush().getData();
            log("success=" + data.getSuccess());
            log("message=" + data.getMessage());
            log("maskedSpt=" + data.getMaskedSpt() + ", costMs=" + data.getCostMs());
            Assertions.assertNotNull(data.getSuccess(), "自检必须给出明确结论");
            log(Boolean.TRUE.equals(data.getSuccess())
                    ? "### 结论：自检通过，微信应能收到测试消息"
                    : "### 结论：自检未通过，原因已直接返回（界面会展示）");

            log("");
            log("===== 3. 自检结果是否回填到批次记录 =====");
            MessageBatchRecordEntity last = messageBatchRecordService.getLastRecordForCurrentUser();
            log("最近记录: id=" + last.getId() + ", spt=" + last.getSpt()
                    + ", success=" + last.getSuccess() + ", errorMsg=" + last.getErrorMsg());
            Assertions.assertEquals(data.getSuccess(), last.getSuccess(),
                    "自检结论必须与批次记录一致，否则界面提示与历史记录会互相矛盾");

            log("");
            log("===== 4. 自检后：推送状态（顶部提示条数据源）=====");
            PushStatusVO after = notifyHistoryController.pushStatus().getData();
            log("bound=" + after.getBound()
                    + ", lastSuccess=" + after.getLastSuccess()
                    + ", lastErrorMsg=" + after.getLastErrorMsg());
            Assertions.assertEquals(data.getSuccess(), after.getLastSuccess());
        } finally {
            // 清理请求上下文，避免影响后续测试
            RequestContextHolder.resetRequestAttributes();
        }

        out.close();
    }
}
