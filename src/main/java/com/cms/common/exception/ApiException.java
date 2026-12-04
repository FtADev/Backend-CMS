package com.cms.common.exception;

import com.cms.common.response.FieldError;

import java.util.List;

/**
 * Base class for every expected (non-bug) failure. Services throw these; the global
 * exception handler turns them into the error envelope. Never catch-and-ignore.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final transient List<FieldError> fields;

    public ApiException(ErrorCode code, String message) {
        this(code, message, null, null);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields) {
        this(code, message, fields, null);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public ErrorCode getCode() {
        return code;
    }

    public List<FieldError> getFields() {
        return fields;
    }
}
