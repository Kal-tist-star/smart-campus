package com.smartcampus.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final TokenRevokeService tokenRevokeService;

    public JwtAuthenticationFilter(JwtUtil jwtUtil, TokenRevokeService tokenRevokeService) {
        this.jwtUtil = jwtUtil;
        this.tokenRevokeService = tokenRevokeService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                Claims claims = jwtUtil.parseToken(token);

                // T-1.6 第一级：登出吊销。已登出的令牌即使签名与有效期都合法，也不再赋予身份。
                boolean revoked = tokenRevokeService.isTokenRevoked(claims.getId());

                // T-1.6 第二级：用户级吊销。禁用账号/改密后，此前签发的令牌一律失效。
                if (!revoked) {
                    Object userIdClaim = claims.get("userId");
                    long issuedAt = claims.getIssuedAt() == null ? 0L : claims.getIssuedAt().getTime();
                    revoked = userIdClaim instanceof Number userIdClaimNumber
                            && tokenRevokeService.isIssuedBeforeRevoke(userIdClaimNumber.longValue(), issuedAt);
                }

                // 任一级吊销命中即不赋权，匿名落到方法末尾 try 之外的统一放行出口；
                // filterChain.doFilter 的所有调用路径都在 try 之外，下游异常不再被本过滤器的 catch 吞掉。
                if (!revoked) {
                    String username = claims.getSubject();
                    String role = claims.get("role", String.class);
                    List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(username, null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            } catch (Exception e) {
                // 令牌无效或过期,保持匿名状态
            }
        }
        filterChain.doFilter(request, response);
    }
}
