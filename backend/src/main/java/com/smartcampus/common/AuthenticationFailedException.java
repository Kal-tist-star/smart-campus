package com.smartcampus.common;

/**
 * 认证失败（用户名/密码错误、账号禁用等）。
 *
 * 单独成类的原因(T-1.7)：原先登录失败抛 RuntimeException，被 GlobalExceptionHandler
 * 的兜底分支吞成 HTTP 200 + body code=500，调用方只能解析 body 才能判断登录失败。
 * 这里由 GlobalExceptionHandler 映射为 HTTP 401，让状态码本身携带语义。
 */
public class AuthenticationFailedException extends RuntimeException {

    public AuthenticationFailedException(String message) {
        super(message);
    }
}
