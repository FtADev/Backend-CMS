package com.cms.common.exception;

import com.cms.common.response.ApiError;
import com.cms.common.response.ErrorBody;
import com.cms.common.response.FieldError;
import com.cms.common.web.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The only place exceptions are translated into HTTP responses. Controllers must not
 * declare their own {@code @ExceptionHandler}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String GENERIC_MESSAGE = "An unexpected error occurred.";

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException ex, HttpServletRequest request) {
        return respond(ex.getCode(), ex.getMessage(), ex.getFields(), ex.getDetails(), request, ex);
    }

    @ExceptionHandler(RateLimitedException.class)
    public ResponseEntity<ApiError> handleRateLimited(RateLimitedException ex,
                                                      HttpServletRequest request) {
        ResponseEntity<ApiError> base = respond(ex.getCode(), ex.getMessage(), ex.getFields(),
                ex.getDetails(), request, null);
        return ResponseEntity.status(base.getStatusCode())
                .header("Retry-After", Long.toString(ex.getRetryAfterSeconds()))
                .body(base.getBody());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleBeanValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<FieldError> fields = new ArrayList<>();
        for (org.springframework.validation.FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fields.add(new FieldError(
                    fieldError.getField(),
                    codeOf(fieldError.getCode()),
                    messageOf(fieldError.getDefaultMessage())));
        }
        ex.getBindingResult().getGlobalErrors().forEach(error ->
                fields.add(new FieldError("_", codeOf(error.getCode()), messageOf(error.getDefaultMessage()))));
        return respond(ErrorCode.VALIDATION_FAILED, "Request validation failed.", fields, null, request, null);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        List<FieldError> fields = ex.getConstraintViolations().stream()
                .map(violation -> new FieldError(
                        violation.getPropertyPath().toString(),
                        codeOf(violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()),
                        messageOf(violation.getMessage())))
                .toList();
        return respond(ErrorCode.VALIDATION_FAILED, "Request validation failed.", fields, null, request, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParameter(MissingServletRequestParameterException ex,
                                                           HttpServletRequest request) {
        List<FieldError> fields = List.of(new FieldError(
                ex.getParameterName(), "REQUIRED", "Parameter is required."));
        return respond(ErrorCode.VALIDATION_FAILED, "Request validation failed.", fields, null, request, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                       HttpServletRequest request) {
        List<FieldError> fields = List.of(new FieldError(
                ex.getName(), "INVALID_TYPE", "Value has an invalid type."));
        return respond(ErrorCode.VALIDATION_FAILED, "Request validation failed.", fields, null, request, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(HttpMessageNotReadableException ex,
                                                         HttpServletRequest request) {
        return respond(ErrorCode.MALFORMED_REQUEST, "Request body is missing or malformed.", null, null, request, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                             HttpServletRequest request) {
        return respond(ErrorCode.METHOD_NOT_ALLOWED,
                "Method " + ex.getMethod() + " is not supported for this resource.", null, null, request, null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex,
                                                               HttpServletRequest request) {
        return respond(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Content type is not supported.", null, null, request, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
        return respond(ErrorCode.NOT_FOUND, "The requested resource was not found.", null, null, request, null);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiError> handleMissingPart(MissingServletRequestPartException ex,
                                                      HttpServletRequest request) {
        List<FieldError> fields = List.of(new FieldError(
                ex.getRequestPartName(), "REQUIRED", "This multipart part is required."));
        return respond(ErrorCode.VALIDATION_FAILED, "Request validation failed.", fields, null, request, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handlePayloadTooLarge(MaxUploadSizeExceededException ex,
                                                          HttpServletRequest request) {
        return respond(ErrorCode.PAYLOAD_TOO_LARGE, "Uploaded payload exceeds the allowed size.", null, null, request, null);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleOptimisticLock(OptimisticLockingFailureException ex,
                                                         HttpServletRequest request) {
        return respond(ErrorCode.CONCURRENT_MODIFICATION, "The resource was modified by someone else. Reload and retry.", null, null, request, null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException ex,
                                                        HttpServletRequest request) {
        log.warn("data_integrity_violation path={} traceId={} cause={}",
                request.getRequestURI(), RequestContext.currentRequestId(),
                ex.getMostSpecificCause().getClass().getSimpleName());
        return respond(ErrorCode.CONFLICT, "The request conflicts with existing data.", null, null, request, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return respond(ErrorCode.ACCESS_DENIED, "Access is denied.", null, null, request, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        return respond(ErrorCode.INTERNAL_ERROR, GENERIC_MESSAGE, null, null, request, ex);
    }

    private ResponseEntity<ApiError> respond(ErrorCode code,
                                             String message,
                                             List<FieldError> fields,
                                             java.util.Map<String, Object> details,
                                             HttpServletRequest request,
                                             Exception cause) {
        String traceId = RequestContext.currentRequestId();
        if (code.isServerError()) {
            log.error("request_failed code={} method={} path={} traceId={}",
                    code, request.getMethod(), request.getRequestURI(), traceId, cause);
        } else {
            log.warn("request_rejected code={} method={} path={} traceId={} message={}",
                    code, request.getMethod(), request.getRequestURI(), traceId, message);
        }
        ApiError body = new ApiError(new ErrorBody(
                code.name(),
                message,
                traceId,
                fields == null || fields.isEmpty() ? null : List.copyOf(fields),
                details == null || details.isEmpty() ? null : java.util.Map.copyOf(details)));
        return ResponseEntity.status(code.getStatus()).body(body);
    }

    private static String codeOf(String code) {
        String resolved = Optional.ofNullable(code).orElse("INVALID");
        return resolved.toUpperCase(Locale.ROOT);
    }

    private static String messageOf(String message) {
        return Optional.ofNullable(message).orElse("Invalid value.");
    }

    /** Exposed for tests: the status used for unexpected failures. */
    static HttpStatus unexpectedStatus() {
        return ErrorCode.INTERNAL_ERROR.getStatus();
    }
}
