package com.cms.security.filter;

import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiError;
import com.cms.common.util.Hashing;
import com.cms.common.web.RequestContext;
import com.cms.config.properties.RateLimitProperties;
import com.cms.security.apiclient.ApiClientAuthenticator;
import com.cms.security.apiclient.ApiClientAuthenticator.AuthenticatedClient;
import com.cms.security.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Optional API-client authentication for the anonymous public surface, plus the public
 * rate-limit buckets.
 *
 * <p>Rules:
 * <ul>
 *   <li>A bearer token is validated only on {@code /api/v1/public/**}; it can never
 *       authenticate an admin route, and it is never treated as a user JWT.</li>
 *   <li>A malformed or invalid token answers 401 and never falls through as anonymous.</li>
 *   <li>A valid token missing the route's scope answers 403.</li>
 *   <li>The client bucket applies to authenticated clients; the IP bucket applies to
 *       anonymous calls. A request is counted once, in exactly one bucket.</li>
 *   <li>No cookie is read here, so CSRF and Origin rules for cookie sessions are
 *       unchanged.</li>
 * </ul>
 */
public class PublicApiFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(PublicApiFilter.class);
    private static final String PREFIX = "/api/v1/public/";
    private static final String IP_BUCKET = "public-ip";
    private static final String CLIENT_BUCKET = "public-client";

    private final ApiClientAuthenticator authenticator;
    private final RateLimiter rateLimiter;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    public PublicApiFilter(ApiClientAuthenticator authenticator, RateLimiter rateLimiter,
                           RateLimitProperties properties, ObjectMapper objectMapper) {
        this.authenticator = authenticator;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Rate limiting is optional; authentication and scope checks are not. Keeping
        // this filter on the public path when limits are disabled prevents a deployment
        // from silently accepting an invalid bearer token as an anonymous request.
        return !request.getRequestURI().startsWith(PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        AuthenticatedClient client = null;
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && !header.isBlank()) {
            client = authenticate(request, response, header);
            if (client == null) {
                return;
            }
        }

        if (properties.enabled()) {
            String bucket;
            String key;
            int limit;
            Duration window = properties.window();
            if (client != null) {
                bucket = CLIENT_BUCKET;
                key = Hashing.sha256Hex("cms-client:" + client.publicId());
                limit = properties.publicPerClient();
            } else {
                bucket = IP_BUCKET;
                key = RequestContext.currentIpHash() == null
                        ? Hashing.sha256Hex("cms-ip:unknown") : RequestContext.currentIpHash();
                limit = properties.publicPerIp();
            }

            if (!rateLimiter.tryAcquire(bucket, key, limit, window)) {
                long retryAfter = rateLimiter.retryAfterSeconds(bucket, key, window);
                reject(response, ErrorCode.RATE_LIMITED, "Too many requests. Try again later.",
                        retryAfter);
                return;
            }
        }

        chain.doFilter(request, response);
    }

    /** @return the authenticated client, or null after a 401/403 response was written */
    private AuthenticatedClient authenticate(HttpServletRequest request,
                                             HttpServletResponse response, String header)
            throws IOException {
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            log.warn("api_client_rejected reason=scheme path={} ipHash={}",
                    request.getRequestURI(), RequestContext.currentIpHash());
            reject(response, ErrorCode.UNAUTHORIZED, "Invalid API client credentials.", -1);
            return null;
        }
        String token = header.substring(7).trim();
        if (token.isEmpty() || token.length() > authenticator.maxTokenLength()) {
            reject(response, ErrorCode.UNAUTHORIZED, "Invalid API client credentials.", -1);
            return null;
        }
        Optional<AuthenticatedClient> found = authenticator.authenticate(token);
        if (found.isEmpty()) {
            log.warn("api_client_rejected reason=invalid path={} ipHash={}",
                    request.getRequestURI(), RequestContext.currentIpHash());
            reject(response, ErrorCode.UNAUTHORIZED, "Invalid API client credentials.", -1);
            return null;
        }
        AuthenticatedClient client = found.get();
        String required = requiredScope(request.getRequestURI());
        if (!client.scopes().contains(required)) {
            log.warn("api_client_forbidden client={} required={} path={}",
                    client.publicId(), required, request.getRequestURI());
            reject(response, ErrorCode.ACCESS_DENIED,
                    "The API client does not have the required scope.", -1);
            return null;
        }

        List<SimpleGrantedAuthority> authorities = client.scopes().stream()
                .map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(client, null, authorities));
        return client;
    }

    static String requiredScope(String path) {
        if (path.startsWith(PREFIX + "menus")) {
            return "menus:read";
        }
        if (path.startsWith(PREFIX + "settings")) {
            return "settings:read";
        }
        return "content:read";
    }

    private void reject(HttpServletResponse response, ErrorCode code, String message,
                        long retryAfterSeconds) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if (retryAfterSeconds > 0) {
            response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
        }
        objectMapper.writeValue(response.getOutputStream(), ApiError.of(code, message));
    }
}
