package com.cms.locale.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Locale creation body. fallback may be absent or null for "no fallback". */
public record CreateLocaleRequest(
        @NotBlank @Size(max = 16) String code,
        @NotBlank @Size(max = 80) String label,
        @NotBlank @Size(max = 3) String direction,
        @Size(max = 16) String fallback,
        Boolean enabled) {
}
