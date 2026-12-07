package com.cms.security.ratelimit;

import com.cms.config.properties.RateLimitProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    @Test
    void allowsUpToTheLimitThenRejects() {
        RateLimiter limiter = new RateLimiter(
                Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC), properties());

        assertThat(limiter.tryAcquire("login", "key", 2, Duration.ofMinutes(5))).isTrue();
        assertThat(limiter.tryAcquire("login", "key", 2, Duration.ofMinutes(5))).isTrue();
        assertThat(limiter.tryAcquire("login", "key", 2, Duration.ofMinutes(5))).isFalse();
        assertThat(limiter.tryAcquire("other-bucket", "key", 2, Duration.ofMinutes(5))).isTrue();
    }

    @Test
    void windowResets() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
        RateLimiter limiter = new RateLimiter(clock, properties());

        assertThat(limiter.tryAcquire("login", "key", 1, Duration.ofMinutes(5))).isTrue();
        assertThat(limiter.tryAcquire("login", "key", 1, Duration.ofMinutes(5))).isFalse();

        clock.advance(Duration.ofMinutes(6));
        assertThat(limiter.tryAcquire("login", "key", 1, Duration.ofMinutes(5))).isTrue();
    }

    private static RateLimitProperties properties() {
        return new RateLimitProperties(null, null, null, null, null, null, null, null);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
