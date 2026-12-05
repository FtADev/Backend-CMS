package com.cms.user.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Account representation returned by the admin user endpoints. {@code activationToken}
 * is present only on creation without a password, and only where the development
 * profile exposes it (never in production).
 */
public record AdminUserResponse(
        UUID id,
        String name,
        String email,
        String roleId,
        String roleName,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        Instant lastLoginAt,
        String activationToken) {
}
