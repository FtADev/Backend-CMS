package com.cms.security.handler;

import com.cms.common.exception.ErrorCode;
import com.cms.common.response.ApiError;
import com.cms.security.service.SecurityLogger;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Authenticated-but-forbidden and CSRF failures, both in the shared 403 envelope. */
@Component
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;
    private final SecurityLogger securityLogger;

    public RestAccessDeniedHandler(ObjectMapper objectMapper, SecurityLogger securityLogger) {
        this.objectMapper = objectMapper;
        this.securityLogger = securityLogger;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        boolean csrfFailure = accessDeniedException instanceof CsrfException;
        ErrorCode code = csrfFailure ? ErrorCode.CSRF_TOKEN_INVALID : ErrorCode.ACCESS_DENIED;
        String message = csrfFailure
                ? "CSRF token is missing or invalid."
                : "Access is denied.";

        if (!csrfFailure) {
            securityLogger.authorizationDenied(request.getRequestURI(),
                    request.getUserPrincipal() == null ? "anonymous" : request.getUserPrincipal().getName());
        }

        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), ApiError.of(code, message));
    }
}
