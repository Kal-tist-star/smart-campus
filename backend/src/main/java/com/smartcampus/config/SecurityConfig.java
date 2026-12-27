package com.smartcampus.config;

import com.smartcampus.security.AiRateLimitFilter;
import com.smartcampus.security.JwtAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final AiRateLimitFilter aiRateLimitFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                          AiRateLimitFilter aiRateLimitFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.aiRateLimitFilter = aiRateLimitFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // SSE(SseEmitter)完成时会触发 ASYNC dispatch,此时 JwtAuthenticationFilter
                        // 已按 OncePerRequestFilter 的默认行为跳过,上下文里没有认证信息;
                        // 若不放行会抛 AccessDeniedException 并打断已经发完的流,前端表现为永远等不到结束
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/config/semester").permitAll()
                        .requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html").permitAll()
                        // 生产分享包由后端直接托管前端静态文件（无需 Node）
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/favicon.ico",
                                "/assets/**").permitAll()
                        .anyRequest().authenticated())
                // 2026-10-30(T-1.7 补全)：区分「没登录」与「没权限」。
                // Spring 默认把匿名用户也走 AccessDeniedHandler，于是所有未登录请求都返 403，
                // 前端无法判断该跳登录页还是提示无权限；这里显式把未认证映射成 401。
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                writeError(response, HttpStatus.UNAUTHORIZED, "未登录或登录已过期"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeError(response, HttpStatus.FORBIDDEN, "无权限执行该操作")))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                // 限流必须在 JWT 之后：过滤器要用登录名做计数键
                .addFilterAfter(aiRateLimitFilter, JwtAuthenticationFilter.class);
        return http.build();
    }

    private static void writeError(jakarta.servlet.http.HttpServletResponse response,
                                   HttpStatus status, String message) throws java.io.IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":" + status.value()
                + ",\"message\":\"" + message + "\",\"data\":null}");
    }
}
