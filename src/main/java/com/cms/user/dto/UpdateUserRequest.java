package com.cms.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/** Partial update; absent fields are left unchanged. */
public record UpdateUserRequest(
        @Size(max = 120) String name,
        @Email @Size(max = 320) String email,
        String roleId,
        Boolean active) {
}
