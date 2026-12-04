package com.cms.auth.service;

import java.time.Instant;
import java.util.UUID;

/**
 * Published after a reset token is stored. The raw token is carried only so the
 * development-only logger can surface it; there is no email delivery in v1.
 */
public record PasswordResetRequestedEvent(UUID userId, String email, String rawToken, Instant expiresAt) {
}
