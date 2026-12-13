package com.gopitch.GoPitch.config;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * In-memory sliding-window rate limiter cho các endpoint nhạy cảm (auth, payment, AI chat).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;
    private static final int AUTH_LIMIT_PER_MIN = 20;
    private static final int ACTION_LIMIT_PER_MIN = 30;

    @Value("${fourstars.rate-limit.enabled:true}")
    private boolean enabled;

    private final Map<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!enabled) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        int limit = resolveLimit(path);
        if (limit <= 0) {
            filterChain.doFilter(request, response);
            return;
        }
        String clientIp = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        String bucketKey = clientIp + ":" + path;
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = buckets.computeIfAbsent(bucketKey, k -> new ArrayDeque<>());
        boolean allowed;
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= WINDOW_MS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() < limit) {
                timestamps.addLast(now);
                allowed = true;
            } else {
                allowed = false;
            }
        }
        if (!allowed) {
            response.setStatus(429);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"statusCode\":429,\"message\":\"Quá nhiều yêu cầu, vui lòng thử lại sau.\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private int resolveLimit(String path) {
        if (path == null) {
            return 0;
        }
        if (path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/register")
                || path.equals("/api/v1/auth/forgot-password")) {
            return AUTH_LIMIT_PER_MIN;
        }
        if (path.equals("/api/v1/payment/create-payment-link") || path.equals("/api/v1/ai/chat")) {
            return ACTION_LIMIT_PER_MIN;
        }
        return 0;
    }

    public void reset() {
        buckets.clear();
    }
}
