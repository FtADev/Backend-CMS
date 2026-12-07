package com.cms.apiclient.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@code token} is non-null only in the create and rotate responses. It is never emitted
 * by list or detail, and the raw token is never stored or logged.
 */
public record ApiClientResponse(
        UUID id,
        String name,
        String description,
        List<String> scopes,
        String status,
        String tokenPrefix,
        Instant expiresAt,
        Instant lastUsedAt,
        Instant revokedAt,
        Instant createdAt,
        String token) {
}
