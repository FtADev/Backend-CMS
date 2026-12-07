package com.cms.security.ratelimit;

import com.cms.config.properties.RateLimitProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory fixed-window limiter for a single instance. Keys are salted hashes (never
 * raw IPs or emails). The map is bounded: expired windows are evicted on a schedule and
 * immediately when the map grows past its configured maximum.
 *
 * <p>Limits are per application instance. A multi-instance deployment needs the Redis
 * integration described in {@code docs/REDIS_PLAN.md}; until then two instances enforce
 * the limit independently.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxEntries;
    private final Duration entryTtl;

    public RateLimiter(Clock clock, RateLimitProperties properties) {
        this.clock = clock;
        this.maxEntries = Math.max(100, properties.maxEntries());
        this.entryTtl = properties.window().plus(properties.window());
    }

    public boolean tryAcquire(String bucket, String hashedKey, int limit, Duration window) {
        if (limit <= 0) {
            return true;
        }
        long now = clock.millis();
        long windowMillis = Math.max(1, window.toMillis());
        String key = bucket + ':' + hashedKey;
        AtomicBoolean allowed = new AtomicBoolean(false);

        windows.compute(key, (ignored, current) -> {
            if (current == null || now - current.startMillis >= windowMillis) {
                allowed.set(true);
                return new Window(now, 1);
            }
            if (current.count < limit) {
                current.count++;
                allowed.set(true);
                return current;
            }
            return current;
        });

        if (windows.size() > maxEntries) {
            evictOverflow(now);
        }
        return allowed.get();
    }

    /** Seconds until the current window resets; used for {@code Retry-After}. */
    public long retryAfterSeconds(String bucket, String hashedKey, Duration window) {
        Window current = windows.get(bucket + ':' + hashedKey);
        if (current == null) {
            return Math.max(1, window.toSeconds());
        }
        long elapsed = clock.millis() - current.startMillis;
        long remaining = window.toMillis() - elapsed;
        return Math.max(1, (remaining + 999) / 1000);
    }

    public int size() {
        return windows.size();
    }

    public void clear() {
        windows.clear();
    }

    @Scheduled(fixedDelayString = "${cms.rate-limit.eviction-interval-ms:60000}")
    public void evictExpired() {
        long now = clock.millis();
        int before = windows.size();
        windows.entrySet().removeIf(entry -> now - entry.getValue().startMillis > entryTtl.toMillis());
        int removed = before - windows.size();
        if (removed > 0) {
            log.debug("rate_limit_evicted count={} remaining={}", removed, windows.size());
        }
    }

    private void evictOverflow(long now) {
        evictExpired();
        int overflow = windows.size() - maxEntries;
        if (overflow <= 0) {
            return;
        }
        List<String> oldest = windows.entrySet().stream()
                .sorted(Comparator.comparingLong(entry -> entry.getValue().startMillis))
                .limit(overflow)
                .map(Map.Entry::getKey)
                .toList();
        oldest.forEach(windows::remove);
        log.debug("rate_limit_overflow_evicted count={} remaining={}", oldest.size(), windows.size());
    }

    private static final class Window {
        private final long startMillis;
        private int count;

        private Window(long startMillis, int count) {
            this.startMillis = startMillis;
            this.count = count;
        }
    }
}
