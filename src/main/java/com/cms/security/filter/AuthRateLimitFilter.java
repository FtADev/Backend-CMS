package com.cms.security.filter;

import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiError;
import com.cms.common.util.Hashing;
import com.cms.security.SecurityProperties;
import com.cms.security.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Per-IP limits for the unauthenticated auth endpoints. Per-email limits live in the
 * services (login lockout, forgot-password), because they need the request body.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final String RESET_LIMIT_BUCKET = "auth-reset-ip";
    private static final int RESET_PER_IP = 10;
    private static final Duration RESET_WINDOW = Duration.ofMinutes(15);

    private final RateLimiter rateLimiter;
    private final SecurityProperties properties;
    private final ObjectMapper objectMapper;

    public AuthRateLimitFilter(RateLimiter rateLimiter, SecurityProperties properties, ObjectMapper objectMapper) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Limit limit = limitFor(request);
        if (limit == null) {
            chain.doFilter(request, response);
            return;
        }

        String clientKey = Hashing.sha256Hex("cms-ip:" + request.getRemoteAddr());
        if (!rateLimiter.tryAcquire(limit.bucket(), clientKey, limit.maxRequests(), limit.window())) {
            response.setStatus(ErrorCode.RATE_LIMITED.getStatus().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setHeader("Retry-After", Long.toString(limit.window().toSeconds()));
            objectMapper.writeValue(response.getOutputStream(),
                    ApiError.of(ErrorCode.RATE_LIMITED, "Too many requests. Try again later."));
            return;
        }

        chain.doFilter(request, response);
    }

    private Limit limitFor(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        SecurityProperties.RateLimit rateLimit = properties.rateLimit();
        return switch (request.getRequestURI()) {
            case "/api/v1/auth/login" ->
                    new Limit("auth-login-ip", rateLimit.loginPerIp(), rateLimit.loginWindow());
            case "/api/v1/auth/refresh" ->
                    new Limit("auth-refresh-ip", rateLimit.refreshPerIp(), rateLimit.refreshWindow());
            case "/api/v1/auth/forgot-password" ->
                    new Limit("auth-forgot-ip", rateLimit.forgotPerIp(), rateLimit.forgotWindow());
            case "/api/v1/auth/reset-password" ->
                    new Limit(RESET_LIMIT_BUCKET, RESET_PER_IP, RESET_WINDOW);
            default -> null;
        };
    }

    private record Limit(String bucket, int maxRequests, Duration window) {
    }
}
