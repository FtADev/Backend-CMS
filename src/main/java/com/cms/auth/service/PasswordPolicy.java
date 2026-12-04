package com.cms.auth.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.security.SecurityProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Password policy: at least 12 characters, at most 72 UTF-8 bytes (BCrypt's limit — the
 * value is rejected rather than silently truncated), not a common password, not the
 * account email.
 */
@Component
public class PasswordPolicy {

    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "password1234", "password12345", "123456789012", "qwertyuiop123",
            "letmein123456", "administrator", "iloveyou12345", "welcome123456");

    private final int minLength;
    private final int maxBytes;

    public PasswordPolicy(SecurityProperties properties) {
        this.minLength = properties.password().minLength();
        this.maxBytes = properties.password().maxBytes();
    }

    public void validate(String password, String email, String field) {
        if (password == null || password.isBlank()) {
            throw invalid(field, "REQUIRED", "Password is required.");
        }
        if (password.length() < minLength) {
            throw invalid(field, "PASSWORD_TOO_SHORT",
                    "Password must be at least " + minLength + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw invalid(field, "PASSWORD_TOO_LONG",
                    "Password must not exceed " + maxBytes + " bytes.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON_PASSWORDS.contains(lower)) {
            throw invalid(field, "PASSWORD_TOO_COMMON", "Password is too common.");
        }
        if (email != null && lower.equals(email.toLowerCase(Locale.ROOT))) {
            throw invalid(field, "PASSWORD_EQUALS_EMAIL", "Password must not be the account email.");
        }
    }

    private static ApiException invalid(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Request validation failed.",
                List.of(new FieldError(field, code, message)));
    }
}
