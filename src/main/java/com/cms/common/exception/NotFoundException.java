package com.cms.common.exception;

/** Requested resource does not exist, or is hidden from the caller. */
public class NotFoundException extends ApiException {

    public NotFoundException(String message) {
        super(ErrorCode.NOT_FOUND, message);
    }

    public static NotFoundException of(String resource, Object identifier) {
        return new NotFoundException(resource + " '" + identifier + "' was not found.");
    }
}
