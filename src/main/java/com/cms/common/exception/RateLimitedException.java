package com.cms.common.exception;

import java.util.List;

/** A rate-limited request; the handler adds the {@code Retry-After} header. */
public class RateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public RateLimitedException(String message, long retryAfterSeconds) {
        this(message, retryAfterSeconds, null);
    }

    public RateLimitedException(String message, long retryAfterSeconds,
                                List<com.cms.common.response.FieldError> fields) {
        super(ErrorCode.RATE_LIMITED, message, fields);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
