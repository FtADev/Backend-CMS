package com.cms.security.filter;

import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiError;
import com.cms.config.properties.CorsProperties;
import com.cms.security.cookie.CookieFactory;
import com.cms.security.service.SecurityLogger;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Second CSRF defence, independent of the token: a cookie-authenticated unsafe request
 * must carry an {@code Origin} (or {@code Referer}) from the configured allowlist. A
 * stolen CSRF cookie alone is therefore not enough.
 *
 * <p>The check is driven by cookie authority only. An {@code Authorization: Bearer}
 * header is not ambient — a browser does not attach it to a cross-site request — so a
 * bearer-only request needs no origin check. A bearer header never exempts a request
 * that also carries session cookies, which keeps this filter correct once API-client
 * bearer authentication arrives.
 */
public class CsrfOriginFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final CorsProperties corsProperties;
    private final ObjectMapper objectMapper;
    private final SecurityLogger securityLogger;

    public CsrfOriginFilter(CorsProperties corsProperties, ObjectMapper objectMapper, SecurityLogger securityLogger) {
        this.corsProperties = corsProperties;
        this.objectMapper = objectMapper;
        this.securityLogger = securityLogger;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SAFE_METHODS.contains(request.getMethod().toUpperCase())
                || !hasCookieAuthority(request)) {
            chain.doFilter(request, response);
            return;
        }

        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank()) {
            origin = originOf(request.getHeader(HttpHeaders.REFERER));
        }

        if (origin == null || !corsProperties.allowedOrigins().contains(origin)) {
            securityLogger.csrfRejected(request.getRequestURI(), origin);
            response.setStatus(ErrorCode.CSRF_ORIGIN_MISMATCH.getStatus().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(response.getOutputStream(),
                    ApiError.of(ErrorCode.CSRF_ORIGIN_MISMATCH, "Request origin is not allowed."));
            return;
        }

        chain.doFilter(request, response);
    }

    private static boolean hasCookieAuthority(HttpServletRequest request) {
        return CookieFactory.read(request, CookieFactory.ACCESS_COOKIE) != null
                || CookieFactory.read(request, CookieFactory.REFRESH_COOKIE) != null;
    }

    private static String originOf(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(referer);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort();
            String defaultPort = "https".equalsIgnoreCase(uri.getScheme()) ? "443" : "80";
            String effectivePort = port == -1 ? defaultPort : Integer.toString(port);
            boolean isDefault = effectivePort.equals(defaultPort);
            return uri.getScheme().toLowerCase() + "://" + uri.getHost().toLowerCase()
                    + (isDefault ? "" : ":" + effectivePort);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
