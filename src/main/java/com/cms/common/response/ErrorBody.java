package com.cms.common.response;

import com.cms.common.exception.ErrorCode;
import com.cms.common.web.RequestContext;

import java.util.List;
import java.util.Map;

/**
 * Body of the error envelope: {@code {"error": {...}}}.
 *
 * @param code    stable {@link ErrorCode} name clients may branch on
 * @param message human-readable message; never contains SQL, stack traces or secrets
 * @param traceId request correlation id (equals the {@code X-Request-ID} response header)
 * @param fields  field-level violations; omitted when not applicable
 * @param details machine-readable transition/context facts; omitted when not applicable
 */
public record ErrorBody(String code, String message, String traceId, List<FieldError> fields,
                        Map<String, Object> details) {

    public static ErrorBody of(ErrorCode code, String message) {
        return of(code, message, null);
    }

    public static ErrorBody of(ErrorCode code, String message, List<FieldError> fields) {
        return new ErrorBody(
                code.name(),
                message,
                RequestContext.currentRequestId(),
                fields == null || fields.isEmpty() ? null : List.copyOf(fields),
                null);
    }
}
