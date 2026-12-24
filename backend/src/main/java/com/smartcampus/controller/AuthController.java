package com.smartcampus.controller;

import com.smartcampus.common.Result;
import com.smartcampus.dto.LoginRequest;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.AuthService;
import io.jsonwebtoken.Claims;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final JwtUtil jwtUtil;
    private final TokenRevokeService tokenRevokeService;

    public AuthController(AuthService authService, JwtUtil jwtUtil, TokenRevokeService tokenRevokeService) {
        this.authService = authService;
        this.jwtUtil = jwtUtil;
        this.tokenRevokeService = tokenRevokeService;
    }

    @PostMapping("/login")
    public Result<String> login(@RequestBody @Valid LoginRequest request) {
        String token = authService.login(request.getUsername(), request.getPassword());
        return Result.ok(token);
    }

    /**
     * 登出（T-1.6）：把当前令牌的 jti 记入吊销表，剩余有效期内该令牌不再被认作已登录。
     *
     * <p>幂等：令牌已过期/已损坏时也返回成功——用户要的是「我已经退出了」这个结果。
     */
    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = "Authorization", required = false) String header) {
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                Claims claims = jwtUtil.parseToken(token);
                long ttl = claims.getExpiration() == null
                        ? 0L
                        : claims.getExpiration().getTime() - System.currentTimeMillis();
                tokenRevokeService.revokeToken(claims.getId(), ttl);
            } catch (Exception ignored) {
                // 令牌本就无效：登出语义已达成
            }
        }
        return Result.ok();
    }
}
