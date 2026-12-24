package com.smartcampus.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 接口限流：同一登录用户每分钟最多 10 次。
 *
 * <p>AI 问答（尤其云端模型）单次成本高、耗时长，被脚本刷会造成额度与算力浪费，
 * 因此在过滤链上做轻量滑动窗口限流，超限直接返回 429。
 * 采用进程内计数器（单机部署足够）；集群部署时应换成 Redis 计数。</p>
 *
 * <p>作用于对话、办事、上传与公告、调休解析接口，知识库状态、灵感建议这类
 * 页面自动轮询的只读接口不计数，避免后台标签页把正常问答挤掉。</p>
 */
@Component
public class AiRateLimitFilter extends OncePerRequestFilter {

    /** 每用户每窗口允许的请求数 */
    static final int MAX_REQUESTS = 10;

    /** 窗口长度：1 分钟 */
    static final long WINDOW_MILLIS = 60_000L;

    private static final Set<String> COSTLY = Set.of(
            "/api/calendar/extract", "/api/ai/kb/rebuild", "/api/ai/kb/upload", "/api/approvals/generate-reason");

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (!uri.startsWith("/api/ai/chat") && !uri.startsWith("/api/approvals/ai-summary/") && !uri.startsWith("/api/events/extract/") && !COSTLY.contains(uri)) {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            // 未登录交给后续安全链处理
            filterChain.doFilter(request, response);
            return;
        }
        String key = authentication.getName();
        long now = System.currentTimeMillis();
        Deque<Long> window = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MILLIS) {
                window.pollFirst();
            }
            if (window.size() >= MAX_REQUESTS) {
                response.setStatus(429);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":429,\"message\":\"请求过于频繁，请稍后再试（每分钟最多 "
                        + MAX_REQUESTS + " 次）\",\"data\":null}");
                return;
            }
            window.addLast(now);
        }
        filterChain.doFilter(request, response);
    }
}
