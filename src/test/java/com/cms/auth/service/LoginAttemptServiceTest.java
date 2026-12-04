package com.cms.auth.service;

import com.cms.security.SecurityProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class LoginAttemptServiceTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final LoginAttemptService service = new LoginAttemptService(clock, new SecurityProperties(
            null, null,
            new SecurityProperties.Login(5, Duration.ofMinutes(15), Duration.ofMinutes(15)),
            null, null, null));

    @Test
    void locksAfterFiveFailuresInTheWindow() {
        for (int i = 0; i < 5; i++) {
            assertThat(service.isLocked("email-hash")).isFalse();
            service.recordFailure("email-hash");
        }
        assertThat(service.isLocked("email-hash")).isTrue();
    }

    @Test
    void lockoutExpires() {
        for (int i = 0; i < 5; i++) {
            service.recordFailure("email-hash");
        }
        assertThat(service.isLocked("email-hash")).isTrue();

        clock.advance(Duration.ofMinutes(16));
        assertThat(service.isLocked("email-hash")).isFalse();
    }

    @Test
    void successClearsFailures() {
        service.recordFailure("email-hash");
        service.recordFailure("email-hash");
        service.recordSuccess("email-hash");

        for (int i = 0; i < 4; i++) {
            service.recordFailure("email-hash");
        }
        assertThat(service.isLocked("email-hash")).isFalse();
    }

    @Test
    void failuresOutsideTheWindowDoNotLock() {
        for (int i = 0; i < 4; i++) {
            service.recordFailure("email-hash");
        }
        clock.advance(Duration.ofMinutes(16));
        service.recordFailure("email-hash");

        assertThat(service.isLocked("email-hash")).isFalse();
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
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
