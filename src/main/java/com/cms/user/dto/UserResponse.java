package com.cms.user.dto;

import java.time.Instant;
import java.util.UUID;

/** Account representation returned by authentication endpoints. */
public record UserResponse(
        UUID id,
        String name,
        String email,
        String roleId,
        String roleName,
        boolean active,
        Instant createdAt,
        Instant updatedAt,
        Instant lastLoginAt) {
}
