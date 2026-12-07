package com.cms.common.exception;

import com.cms.common.response.FieldError;

import java.util.List;
import java.util.Map;

/**
 * Base class for every expected (non-bug) failure. Services throw these; the global
 * exception handler turns them into the error envelope. Never catch-and-ignore.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final transient List<FieldError> fields;
    private final transient Map<String, Object> details;

    public ApiException(ErrorCode code, String message) {
        this(code, message, null, null, null);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields) {
        this(code, message, fields, null, null);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields, Throwable cause) {
        this(code, message, fields, null, cause);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields,
                        Map<String, Object> details) {
        super(message, null);
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public ApiException(ErrorCode code, String message, List<FieldError> fields,
                        Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public ErrorCode getCode() {
        return code;
    }

    public List<FieldError> getFields() {
        return fields;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
