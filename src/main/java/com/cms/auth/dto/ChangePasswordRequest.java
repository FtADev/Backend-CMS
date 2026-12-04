package com.cms.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required.")
        @Size(max = 200, message = "Current password is too long.")
        String currentPassword,

        @NotBlank(message = "New password is required.")
        @Size(max = 200, message = "New password is too long.")
        String newPassword) {
}
