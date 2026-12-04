package com.cms.security.ratelimit;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory fixed-window limiter for a single instance. Keys are salted hashes (never
 * raw IPs or emails). The map is bounded: stale windows are evicted opportunistically
 * and the limiter never performs blocking I/O.
 */
@Component
public class RateLimiter {

    private static final int MAX_ENTRIES = 10_000;

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    public boolean tryAcquire(String bucket, String hashedKey, int limit, Duration window) {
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

        if (windows.size() > MAX_ENTRIES) {
            evictStale(now);
        }
        return allowed.get();
    }

    public void clear() {
        windows.clear();
    }

    private void evictStale(long now) {
        windows.entrySet().removeIf(entry -> now - entry.getValue().startMillis > Duration.ofHours(1).toMillis());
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
