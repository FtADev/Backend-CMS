package com.cms.security.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Dedicated {@code SECURITY} logger. Events carry identifiers and hashes only: never a
 * password, token, cookie value or Authorization header.
 */
@Component
public class SecurityLogger {

    private static final Logger SECURITY = LoggerFactory.getLogger("SECURITY");

    public void loginSucceeded(UUID userId) {
        SECURITY.info("event=auth.login.succeeded userId={}", userId);
    }

    public void loginFailed(String emailHash, UUID userId, String reason) {
        SECURITY.info("event=auth.login.failed emailHash={} userId={} reason={}", emailHash, userId, reason);
    }

    public void lockout(String emailHash) {
        SECURITY.info("event=auth.login.locked emailHash={}", emailHash);
    }

    public void refreshSucceeded(UUID userId, UUID familyId) {
        SECURITY.info("event=auth.refresh.succeeded userId={} familyId={}", userId, familyId);
    }

    public void refreshRejected(UUID userId, String reason) {
        SECURITY.info("event=auth.refresh.rejected userId={} reason={}", userId, reason);
    }

    public void refreshReuseDetected(UUID userId, UUID familyId) {
        SECURITY.warn("event=auth.refresh.reuse_detected userId={} familyId={}", userId, familyId);
    }

    public void tokenStale(UUID userId) {
        SECURITY.info("event=auth.token.stale userId={}", userId);
    }

    public void tokenRejected(String reason) {
        SECURITY.info("event=auth.token.rejected reason={}", reason);
    }

    public void loggedOut(UUID userId, UUID familyId) {
        SECURITY.info("event=auth.logout userId={} familyId={}", userId, familyId);
    }

    public void passwordChanged(UUID userId) {
        SECURITY.info("event=auth.password.changed userId={}", userId);
    }

    public void passwordResetRequested(UUID userId) {
        SECURITY.info("event=auth.password.reset_requested userId={}", userId);
    }

    public void passwordResetCompleted(UUID userId) {
        SECURITY.info("event=auth.password.reset_completed userId={}", userId);
    }

    public void csrfRejected(String path, String origin) {
        SECURITY.info("event=security.csrf.rejected path={} origin={}", path, origin);
    }

    public void authorizationDenied(String path, String principal) {
        SECURITY.info("event=security.access.denied path={} principal={}", path, principal);
    }
}
