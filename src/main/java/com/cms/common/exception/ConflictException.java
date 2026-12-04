package com.cms.common.exception;

/** The request conflicts with current server state (duplicate key, version mismatch). */
public class ConflictException extends ApiException {

    public ConflictException(String message) {
        super(ErrorCode.CONFLICT, message);
    }
}
