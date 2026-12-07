package com.cms.locale.dto;

/** Exactly the frontend Locale shape: fallback is the fallback locale code or null. */
public record LocaleResponse(String code, String label, String direction,
                             String fallback, boolean enabled) {
}
