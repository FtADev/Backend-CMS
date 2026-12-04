package com.cms.common.response;

import com.cms.common.exception.ErrorCode;

/** Top-level error envelope. Identical shape for the admin and public API surfaces. */
public record ApiError(ErrorBody error) {

    public static ApiError of(ErrorCode code, String message) {
        return new ApiError(ErrorBody.of(code, message));
    }

    public static ApiError of(ErrorCode code, String message, java.util.List<FieldError> fields) {
        return new ApiError(ErrorBody.of(code, message, fields));
    }
}
