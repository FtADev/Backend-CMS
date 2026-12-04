package com.cms.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank(message = "Reset token is required.")
        @Size(max = 200, message = "Reset token is too long.")
        String token,

        @NotBlank(message = "Password is required.")
        @Size(max = 200, message = "Password is too long.")
        String password) {
}
