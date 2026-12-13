package io.github.xiaocan.config;

/**
 * 鉴权失败（未登录 / token 失效）。与业务错误的区别：全局异常处理器将其映射为
 * HTTP 401，前端 axios 拦截器据此清除本地 token 并弹出登录引导，而不是让用户
 * 对着一堆 400 的业务报错猜原因。
 */
public class AuthException extends RuntimeException {

    private final String message;

    public AuthException(String message) {
        super(message);
        this.message = message;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
