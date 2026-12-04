package com.cms.common.response;

import com.cms.common.web.RequestContext;

import java.time.Instant;

/**
 * Success envelope: {@code {"data": ..., "meta": {"requestId": "...", "timestamp": "..."}}}.
 */
public record ApiResponse<T>(T data, Meta meta) {

    public record Meta(String requestId, Instant timestamp) {

        public static Meta of() {
            return new Meta(RequestContext.currentRequestId(), Instant.now());
        }
    }

    public static <T> ApiResponse<T> of(T data) {
        return new ApiResponse<>(data, Meta.of());
    }

    public static ApiResponse<Void> empty() {
        return new ApiResponse<>(null, Meta.of());
    }
}
