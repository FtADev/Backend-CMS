package com.cms.common.response;

/**
 * One offending request field, as returned in {@code error.fields[]}.
 *
 * @param path    dotted path into the request payload (for example {@code data.title})
 * @param code    stable machine-readable reason (for example {@code NotBlank})
 * @param message human-readable message safe to display
 */
public record FieldError(String path, String code, String message) {
}
