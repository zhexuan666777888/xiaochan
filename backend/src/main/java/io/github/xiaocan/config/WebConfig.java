package io.github.xiaocan.config;

import jakarta.annotation.Resource;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web配置类
 * 用于配置静态资源和跨域请求
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Resource
    private SystemConfig systemConfig;

    @Resource
    private io.github.xiaocan.service.UserService userService;

    @Override
    public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
        registry.addInterceptor(new org.springframework.web.servlet.HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                                     jakarta.servlet.http.HttpServletResponse response, Object handler) {
                if (!"OPTIONS".equals(request.getMethod())) {
                    // 在调用上游、读取快照之前鉴权，避免各控制器吞掉登录异常后继续执行。
                    userService.getByCurrentRequest();
                    if (request.getRequestURI().endsWith("/api/xiaochan/query")
                            || request.getRequestURI().endsWith("/api/compare/stack-rebate")) {
                        response.setHeader("X-XC-Refresh", "1");
                    }
                }
                return true;
            }
        }).addPathPatterns("/api/**").excludePathPatterns(
                "/api/user/login", "/api/user/register-account", "/api/user/register",
                "/api/user/sendSptCode", "/api/user/getUserInfo", "/api/image/proxy");
    }

    /**
     * 配置跨域请求。
     * <p>
     * 不再放开 "*" + allowCredentials(true)（任意网站可带凭据跨域读写本机数据）。
     * 默认只允许本机开发端口（vite 5173 等），需要分域部署时改
     * {@code system.allowed-origins} 配置。
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns(systemConfig.getAllowedOrigins().toArray(new String[0]))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("X-XC-Source","X-XC-Refresh","X-XC-Confirmed-At")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
