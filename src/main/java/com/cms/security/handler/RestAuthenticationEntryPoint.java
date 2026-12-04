package com.cms.security.handler;

import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiError;
import com.cms.security.filter.AuthFailure;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Anonymous access to a protected route returns the shared 401 envelope, never a
 * redirect. When the JWT filter rejected a stale token, the precise code is preserved
 * so the SPA knows to refresh rather than re-prompt for credentials.
 */
@Component
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    public RestAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        Object failure = request.getAttribute(AuthFailure.ATTRIBUTE);
        ErrorCode code = failure instanceof ErrorCode errorCode ? errorCode : ErrorCode.UNAUTHORIZED;
        String message = code == ErrorCode.TOKEN_STALE
                ? "Session is no longer valid. Sign in again."
                : "Authentication is required.";

        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), ApiError.of(code, message));
    }
}
