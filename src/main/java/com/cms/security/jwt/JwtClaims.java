package com.cms.security.jwt;

import java.time.Instant;
import java.util.UUID;

/** Validated claims of an access token. */
public record JwtClaims(
        UUID userId,
        int tokenVersion,
        UUID familyId,
        String jwtId,
        Instant issuedAt,
        Instant expiresAt) {
}
