package com.cms.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Creating an account. Without a password the account gets an unusable hash and a
 * single-use activation token (no SMTP in v1); {@code roleId} is the role code.
 */
public record CreateUserRequest(
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Email @Size(max = 320) String email,
        String password,
        @NotBlank String roleId) {
}
