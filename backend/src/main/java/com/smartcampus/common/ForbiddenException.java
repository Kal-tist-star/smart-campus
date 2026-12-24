package com.smartcampus.common;

/**
 * 越权访问（T-1.7 的 403 补全）。
 *
 * <p>与 {@link AuthenticationFailedException} 成对出现，避免两者混在裸 RuntimeException 里：
 * <ul>
 *   <li>401 = 没登录 / 凭证不对（AuthenticationFailedException）</li>
 *   <li>403 = 身份合法，但没有操作这个资源的权限（本类）</li>
 * </ul>
 *
 * <p>修复前两者都走 GlobalExceptionHandler 的 RuntimeException 兜底，
 * HTTP 状态一律 200 + body code=500，前端/自动化只能靠正文猜。
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
