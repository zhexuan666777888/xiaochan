package io.github.xiaocan.config;

import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WebAuthenticationTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestWebConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void tearDown() { context.close(); }

    @ParameterizedTest
    @ValueSource(strings = {"/api/compare/stack-rebate", "/api/compare/pool-status", "/api/xiaoxiao/taskList",
            "/api/wmmt/shopList", "/api/xiaochan/query", "/api/store/search", "/api/location",
            "/api/notify-history/pushed-history", "/api/store-inventory-history/shop"})
    void privateEndpointsRejectAnonymousRequests(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/user/login", "/api/user/register-account", "/api/user/register",
            "/api/user/sendSptCode", "/api/user/getUserInfo", "/api/image/proxy"})
    void publicEntryPointsRemainAccessible(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/compare/stack-rebate", "/api/location", "/api/notify-history/pushed-history"})
    void authenticatedRequestsReachController(String path) throws Exception {
        mvc.perform(get(path).header("token", "valid-test-token")).andExpect(status().isOk());
    }

    @org.springframework.boot.test.context.TestConfiguration
    @EnableWebMvc
    @Import({WebConfig.class, GlobalResultExceptionHandler.class, Endpoint.class})
    static class TestWebConfig {
        @Bean SystemConfig systemConfig() { return new SystemConfig(); }
        @Bean UserService userService() {
            UserService service = mock(UserService.class);
            when(service.getByCurrentRequest()).thenAnswer(invocation -> {
                var request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
                if (!"valid-test-token".equals(request.getHeader("token"))) throw new AuthException("请先登录");
                UserEntity user = new UserEntity();
                user.setId(7);
                return user;
            });
            return service;
        }
    }

    @RestController
    @org.springframework.boot.test.context.TestComponent
    static class Endpoint {
        @RequestMapping("/api/**") String api() { return "ok"; }
    }
}
