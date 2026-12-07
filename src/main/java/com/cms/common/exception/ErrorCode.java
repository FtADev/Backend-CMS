package com.cms.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Stable machine-readable error codes. Clients may branch on {@link #name()}; the
 * human-readable message may change.
 */
public enum ErrorCode {

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST),
    INVALID_SORT(HttpStatus.BAD_REQUEST),
    INVALID_FILTER(HttpStatus.BAD_REQUEST),
    INVALID_RESET_TOKEN(HttpStatus.BAD_REQUEST),
    RESET_TOKEN_EXPIRED(HttpStatus.BAD_REQUEST),

    UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    TOKEN_STALE(HttpStatus.UNAUTHORIZED),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED),
    TOKEN_ALREADY_ROTATED(HttpStatus.UNAUTHORIZED),
    REFRESH_TOKEN_REUSED(HttpStatus.UNAUTHORIZED),
    REFRESH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED),
    ACCOUNT_DISABLED(HttpStatus.UNAUTHORIZED),

    ACCESS_DENIED(HttpStatus.FORBIDDEN),
    SELF_MODIFICATION_FORBIDDEN(HttpStatus.FORBIDDEN),
    CSRF_TOKEN_INVALID(HttpStatus.FORBIDDEN),
    CSRF_ORIGIN_MISMATCH(HttpStatus.FORBIDDEN),

    NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    CONFLICT(HttpStatus.CONFLICT),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT),
    INVALID_STATUS_TRANSITION(HttpStatus.CONFLICT),
    DUPLICATE_KEY(HttpStatus.CONFLICT),
    ROLE_IN_USE(HttpStatus.CONFLICT),
    MEDIA_IN_USE(HttpStatus.CONFLICT),
    FIELD_KEY_IMMUTABLE(HttpStatus.CONFLICT),
    FIELD_TYPE_IMMUTABLE(HttpStatus.CONFLICT),
    FIELD_REMOVAL_FORBIDDEN(HttpStatus.CONFLICT),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
    ENTRY_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    UNPROCESSABLE_ENTITY(HttpStatus.UNPROCESSABLE_ENTITY),
    SCHEMA_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
    ENTRY_VALIDATION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY),
    COMPONENT_CYCLE(HttpStatus.UNPROCESSABLE_ENTITY),
    COMPONENT_DEPTH_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    ACCOUNT_TEMPORARILY_LOCKED(HttpStatus.TOO_MANY_REQUESTS),
    DATABASE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public boolean isServerError() {
        return status.is5xxServerError();
    }
}
