package io.github.xiaochan;

import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.UserVO;
import io.github.xiaocan.service.SptService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Field;
import java.util.Map;

@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:auth_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;NON_KEYWORDS=USER",
        "spring.sql.init.mode=always",
        "system.auth-local-mode=false",
        "spring.task.scheduling.enabled=false"
})
class UserAuthAndBindTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.github.xiaocan.service.WmmtService wmmtService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.github.xiaocan.service.MessageService messageService;

    @Resource
    private UserService userService;

    @Resource
    private SptService sptService;

    @Resource
    private javax.sql.DataSource dataSource;

    @Resource
    private org.springframework.context.ApplicationContext applicationContext;

    @Test
    void testContextIsIsolatedFromProductionDataAndScheduledTasks() throws Exception {
        try (var connection = dataSource.getConnection()) {
            Assertions.assertTrue(connection.getMetaData().getURL().startsWith("jdbc:h2:mem:auth_test"));
        }
        Assertions.assertFalse(applicationContext.containsBean(
                "org.springframework.context.annotation.internalScheduledAnnotationProcessor"));
        org.mockito.Mockito.verifyNoInteractions(messageService);
    }

    @Test
    void publicModeRejectsAnonymousDefaultAndUnknownTokens() {
        Assertions.assertThrows(io.github.xiaocan.config.AuthException.class, () -> userService.getByToken(null));
        Assertions.assertThrows(io.github.xiaocan.config.AuthException.class,
                () -> userService.getByToken("default_local_token"));
        Assertions.assertThrows(io.github.xiaocan.config.AuthException.class,
                () -> userService.getByToken("unknown-test-token"));
    }

    @Test
    void testRegisterLoginAndBind() throws Exception {
        String testUser = "testuser_" + System.currentTimeMillis();
        String testPass = "password123";

        // 1. 注册账号
        UserVO regVo = userService.registerAccount(testUser, testPass);
        Assertions.assertNotNull(regVo.getId());
        Assertions.assertEquals(testUser, regVo.getUsername());
        Assertions.assertNotNull(regVo.getToken());

        // 2. 账号密码登录
        UserVO loginVo = userService.login(testUser, testPass);
        Assertions.assertEquals(regVo.getId(), loginVo.getId());
        Assertions.assertEquals(testUser, loginVo.getUsername());

        // 3. 密码错误测试
        Assertions.assertThrows(Exception.class, () -> userService.login(testUser, "wrongpass"));

        // 4. 模拟请求上下文（带该用户的 token）
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("token", loginVo.getToken());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        try {
            // 验证 getByCurrentRequest 能拿到该用户
            UserEntity current = userService.getByCurrentRequest();
            Assertions.assertEquals(regVo.getId(), current.getId());

            // 5. 模拟 SPT 验证码并绑定到当前账号
            String testSpt = "SPT_test_token_" + System.currentTimeMillis();
            String testCode = "123456";

            // 使用反射向 SptService 注入模拟待校验验证码
            Field codeMapField = SptService.class.getDeclaredField("codeMap");
            codeMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, Object> codeMap = (Map<String, Object>) codeMapField.get(sptService);

            // SptService.PendingCode
            Class<?> pendingCodeClass = Class.forName("io.github.xiaocan.service.SptService$PendingCode");
            var constructor = pendingCodeClass.getDeclaredConstructor(String.class, long.class, int.class);
            constructor.setAccessible(true);
            Object pendingCode = constructor.newInstance(testCode, System.currentTimeMillis() + 300_000L, 0);
            codeMap.put("spt:code:" + testSpt, pendingCode);

            // 执行绑定
            UserVO boundVo = userService.bindSpt(testSpt, testCode);
            Assertions.assertEquals(testSpt, boundVo.getSpt());
            Assertions.assertEquals(loginVo.getToken(), boundVo.getToken(), "绑定 SPT 绝不能改变当前用户的登录 token");
            Assertions.assertEquals(testUser, boundVo.getUsername());

            // 再次查库验证
            UserEntity inDb = userService.getById(regVo.getId());
            Assertions.assertEquals(testSpt, inDb.getSpt());

            // 6. 绑定歪麦与晓晓令牌
            userService.updateWaimaiToken(regVo.getId(), "waimai_token_123");
            userService.updateXiaoxiaoToken(regVo.getId(), "xiaoxiao_token_456");

            inDb = userService.getById(regVo.getId());
            Assertions.assertEquals("waimai_token_123", inDb.getWaimaiToken());
            Assertions.assertEquals("xiaoxiao_token_456", inDb.getXiaoxiaoToken());

            // 7. 解绑 SPT
            UserVO unbindVo = userService.unbindSpt();
            Assertions.assertNull(unbindVo.getSpt());

            inDb = userService.getById(regVo.getId());
            Assertions.assertNull(inDb.getSpt());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        // 8. 测试多用户后台任务场景下的 Token 解析 (LocationEntity 绑定用户，无 HTTP 上下文)
        io.github.xiaocan.model.entity.LocationEntity loc = new io.github.xiaocan.model.entity.LocationEntity();
        loc.setUserId(regVo.getId());
        String resolvedXiaoxiao = xiaoxiaoRatioAdapter.resolveToken(loc, null);
        Assertions.assertEquals("xiaoxiao_token_456", resolvedXiaoxiao, "后台任务必须根据位置绑定的 userId 解析出对应的晓晓令牌");
    }

    @Resource
    private io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter;
}
