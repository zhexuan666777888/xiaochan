package io.github.xiaocan.config;

import io.github.xiaocan.model.BaseResult;
import jakarta.annotation.Priority;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

@Slf4j
@ControllerAdvice
@ResponseBody
@Priority(1)
public class GlobalResultExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public BaseResult<?> handleBusinessException(HttpServletResponse response, BusinessException e) {
        setResponseStatus(response, HttpStatus.BAD_REQUEST);
        log.warn(e.getMessage(), e);
        return buildError(e.getMessage());
    }

    /**
     * 鉴权失败统一 401：前端拦截器收到 401 会清掉本地失效 token 并打开登录引导，
     * 用户不再对着一堆 400 业务报错猜原因。
     */
    @ExceptionHandler(AuthException.class)
    public BaseResult<?> handleAuthException(HttpServletResponse response, AuthException e) {
        setResponseStatus(response, HttpStatus.UNAUTHORIZED);
        log.warn("鉴权失败: {}", e.getMessage());
        return buildError(e.getMessage());
    }

    /**
     * 处理@Valid注解校验失败异常（用于@RequestBody）
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public BaseResult<?> handleMethodArgumentNotValidException(HttpServletResponse response, MethodArgumentNotValidException e) {
        setResponseStatus(response, HttpStatus.BAD_REQUEST);
        String errorMessage = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining(", "));
        log.warn("参数校验失败: {}", errorMessage);
        return buildError(errorMessage);
    }

    /**
     * 处理@Valid注解校验失败异常（用于@RequestParam、@PathVariable等）
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public BaseResult<?> handleConstraintViolationException(HttpServletResponse response, ConstraintViolationException e) {
        setResponseStatus(response, HttpStatus.BAD_REQUEST);
        String errorMessage = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.joining(", "));
        log.warn("参数校验失败: {}", errorMessage);
        return buildError(errorMessage);
    }

    /**
     * 处理绑定异常
     */
    @ExceptionHandler(BindException.class)
    public BaseResult<?> handleBindException(HttpServletResponse response, BindException e) {
        setResponseStatus(response, HttpStatus.BAD_REQUEST);
        String errorMessage = e.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining(", "));
        log.warn("参数绑定失败: {}", errorMessage);
        return buildError(errorMessage);
    }
    @ExceptionHandler(NoResourceFoundException.class)
    public BaseResult<?> handleNoResourceFoundException(HttpServletResponse response, NoResourceFoundException e) {
        setResponseStatus(response, HttpStatus.NOT_FOUND);
        // 以前这里不打日志，前端弹「url路径不存在」时完全无从判断到底是哪个 URL 打错了，
        // 只能靠猜。把方法和路径打出来，一眼就能定位。
        log.warn("请求了不存在的接口: {} {}（前端调用了后端未实现的路径？）",
                e.getHttpMethod(), e.getResourcePath());
        return buildError("url路径不存在");
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public BaseResult<?> handleHttpMessageNotReadableException(HttpServletResponse response, org.springframework.http.converter.HttpMessageNotReadableException e) {
        setResponseStatus(response, HttpStatus.BAD_REQUEST);
        log.warn("请求体解析异常: {}", e.getMessage());
        return buildError("请求参数格式异常");
    }

    @ExceptionHandler(Exception.class)
    public BaseResult<?> handleException(HttpServletResponse response, Exception e) {
        setResponseStatus(response, HttpStatus.INTERNAL_SERVER_ERROR);
        log.error(e.getMessage(), e);
        return buildError(null);
    }

    /**
     * 按错误类型返回真实 HTTP 状态码（400/404/500），
     * 便于监控与网关按状态码告警；响应体仍是 BaseResult，前端从 body.msg 取可读消息。
     */
    protected void setResponseStatus(HttpServletResponse response, HttpStatus status){
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
    }

    protected BaseResult<?> buildError(String msg) {
        if (StringUtils.isNoneBlank(msg)) {
            return BaseResult.error(msg);
        }
        return BaseResult.error("服务器异常");
    }

}