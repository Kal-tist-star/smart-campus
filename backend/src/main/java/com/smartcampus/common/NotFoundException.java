package com.smartcampus.common;

/**
 * 资源不存在（T-1.9 越权语义收口的配套异常）。
 *
 * <p>与 {@link ForbiddenException} 分工，避免「不存在」和「无权访问」再次混成一条
 * 裸 RuntimeException（HTTP 200 + code=500）：
 * <ul>
 *   <li>404 = 资源不存在，或已被软删除（对调用方而言等同不存在）</li>
 *   <li>403 = 资源存在，但当前身份无权访问（本类不参与）</li>
 * </ul>
 *
 * <p>对软删除资源返回 404 而不是 403，是为了不向调用方泄露「这个 id 曾经存在」。
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
