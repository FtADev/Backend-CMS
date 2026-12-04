package com.cms.user.dto;

import java.time.Instant;
import java.util.UUID;

/** Read projection of an account; never contains the password hash. */
public record UserAccount(
        UUID id,
        String email,
        String name,
        String passwordHash,
        UUID roleId,
        String roleCode,
        String roleName,
        boolean active,
        int tokenVersion,
        Instant lastLoginAt,
        Instant createdAt,
        Instant updatedAt) {
}
