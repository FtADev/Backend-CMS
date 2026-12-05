package com.cms.user.dto;

import java.time.Instant;

/**
 * A single-use token returned by an admin-initiated reset. {@code token} is omitted
 * outside development (no email delivery in v1), but the reset is always created.
 */
public record IssuedTokenResponse(String token, Instant expiresAt) {
}
