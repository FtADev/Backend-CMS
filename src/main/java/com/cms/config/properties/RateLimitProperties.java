package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Rate-limit buckets added in Phase 8. Authentication buckets stay in
 * {@link com.cms.security.SecurityProperties.RateLimit}; these cover the public API and
 * media uploads.
 *
 * <p>All limits are per application instance until Redis is introduced.
 */
@ConfigurationProperties(prefix = "cms.rate-limit")
public record RateLimitProperties(
        Boolean enabled,
        Integer publicPerIp,
        Integer publicPerClient,
        Duration window,
        Integer mediaUploadPerUser,
        Duration mediaUploadWindow,
        Integer maxEntries,
        Long evictionIntervalMs) {

    public RateLimitProperties {
        enabled = enabled == null || enabled;
        publicPerIp = positive(publicPerIp, 120);
        publicPerClient = positive(publicPerClient, 600);
        window = window == null || window.isZero() || window.isNegative() ? Duration.ofMinutes(1) : window;
        mediaUploadPerUser = positive(mediaUploadPerUser, 30);
        mediaUploadWindow = mediaUploadWindow == null || mediaUploadWindow.isZero() || mediaUploadWindow.isNegative()
                ? Duration.ofMinutes(1) : mediaUploadWindow;
        maxEntries = positive(maxEntries, 10_000);
        evictionIntervalMs = evictionIntervalMs == null || evictionIntervalMs <= 0
                ? 60_000L : evictionIntervalMs;
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }
}
