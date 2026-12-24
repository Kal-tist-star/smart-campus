package com.smartcampus.common;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 已登录但无权限 → HTTP 403。
     * 2026-10-30 补：原来只把 body.code 设成 403，HTTP 状态仍是 200，等于「没权限」在传输层看不出来。
     */
    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Result<Void> handleAccessDenied(AccessDeniedException e) {
        return Result.fail(403, "无权限执行该操作");
    }

    /**
     * 认证失败 → HTTP 401(T-1.7)。比兜底 RuntimeException 分支更具体，Spring 优先命中。
     * body 仍保留 Result 结构(code=401)，兼容只读 body 的老调用方。
     */
    @ExceptionHandler(AuthenticationFailedException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Result<Void> handleAuthenticationFailed(AuthenticationFailedException e) {
        return Result.fail(401, e.getMessage());
    }

    /**
     * 越权 → HTTP 403（T-1.7 补全）。与 401 分工：401 是「没确认你是谁」，403 是「确认了但你不能碰这个」。
     * 修复前这类异常走 RuntimeException 兜底，HTTP 200 + code=500，前端只能靠正文猜。
     */
    @ExceptionHandler(ForbiddenException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Result<Void> handleForbidden(ForbiddenException e) {
        return Result.fail(403, e.getMessage());
    }

    /**
     * 资源不存在 / 已删除 → HTTP 404（T-1.9 收口补齐）。
     * 与 403 分工：403 是「资源在，但你不能碰」；404 是「查不到」，对软删除资源同样用 404，
     * 避免把「这个 id 曾经存在」暴露给越权调用方。
     */
    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNotFound(NotFoundException e) {
        return Result.fail(404, e.getMessage());
    }

    /**
     * 参数格式错误 → HTTP 400。
     * 2026-12-01 补（任务4）：日期等入参解析失败原先走 RuntimeException 兜底，HTTP 仍是 200，
     * 调用方只能从正文猜；单独收口成 400。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleIllegalArgument(IllegalArgumentException e) {
        return Result.fail(400, e.getMessage());
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public Result<Void> handleDataAccess(org.springframework.dao.DataAccessException e) {
        org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class).error("数据库请求失败 {}",e.getClass().getSimpleName());
        return Result.fail("暂时无法读取或保存数据，请刷新后重试或联系管理员");
    }

    @ExceptionHandler(RuntimeException.class)
    public Result<Void> handleRuntimeException(RuntimeException e) {
        return Result.fail(e.getMessage());
    }
}
