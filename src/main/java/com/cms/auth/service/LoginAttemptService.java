package com.cms.auth.service;

import com.cms.security.SecurityProperties;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-email failure tracking: {@code maxFailures} failures inside {@code failureWindow}
 * lock the account for {@code lockoutDuration}, even if the next password is correct.
 * In-memory for Phase 2 (single instance); the Redis phase moves it without changing the
 * contract. Keys are caller-supplied hashes, never raw emails.
 */
@Service
public class LoginAttemptService {

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxFailures;
    private final Duration failureWindow;
    private final Duration lockoutDuration;

    public LoginAttemptService(Clock clock, SecurityProperties properties) {
        this.clock = clock;
        SecurityProperties.Login login = properties.login();
        this.maxFailures = login.maxFailures();
        this.failureWindow = login.failureWindow();
        this.lockoutDuration = login.lockoutDuration();
    }

    public boolean isLocked(String emailHash) {
        Attempt attempt = attempts.get(emailHash);
        if (attempt == null) {
            return false;
        }
        synchronized (attempt) {
            return attempt.lockedUntil != null && attempt.lockedUntil.isAfter(clock.instant());
        }
    }

    public void recordFailure(String emailHash) {
        Instant now = clock.instant();
        attempts.compute(emailHash, (key, current) -> {
            Attempt attempt = current == null ? new Attempt() : current;
            synchronized (attempt) {
                prune(attempt, now);
                attempt.failures.addLast(now);
                if (attempt.failures.size() >= maxFailures) {
                    attempt.lockedUntil = now.plus(lockoutDuration);
                    attempt.failures.clear();
                }
            }
            return attempt;
        });
    }

    public void recordSuccess(String emailHash) {
        attempts.remove(emailHash);
    }

    public void clear() {
        attempts.clear();
    }

    private void prune(Attempt attempt, Instant now) {
        Instant threshold = now.minus(failureWindow);
        while (!attempt.failures.isEmpty() && attempt.failures.peekFirst().isBefore(threshold)) {
            attempt.failures.removeFirst();
        }
    }

    private static final class Attempt {
        private final Deque<Instant> failures = new ArrayDeque<>();
        private Instant lockedUntil;
    }
}
