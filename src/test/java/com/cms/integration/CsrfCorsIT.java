package com.cms.integration;

import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CsrfCorsIT extends AbstractAuthIT {

    private Map<String, String> changePasswordBody() {
        return Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD);
    }

    @Test
    void cookieAuthenticatedWriteWithoutCsrfTokenIsRejected() throws Exception {
        String email = uniqueEmail("csrf-missing");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);
        Session withoutCsrf = new Session(session.accessToken(), session.refreshToken(), null);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), withoutCsrf)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changePasswordBody())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    void cookieAuthenticatedWriteWithCsrfTokenSucceeds() throws Exception {
        String email = uniqueEmail("csrf-ok");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changePasswordBody())))
                .andExpect(status().isNoContent());
    }

    @Test
    void foreignOriginIsRejectedEvenWithAValidToken() throws Exception {
        String email = uniqueEmail("csrf-origin");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changePasswordBody())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_ORIGIN_MISMATCH"));
    }

    @Test
    void missingOriginIsRejectedForCookieAuthenticatedWrites() throws Exception {
        String email = uniqueEmail("csrf-no-origin");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changePasswordBody())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_ORIGIN_MISMATCH"));
    }

    @Test
    void bearerHeaderDoesNotExemptCookieAuthenticatedWritesFromOriginChecks() throws Exception {
        String email = uniqueEmail("csrf-bearer-cookie");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changePasswordBody())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CSRF_ORIGIN_MISMATCH"));
    }

    @Test
    void bearerOnlyRequestIsNotSubjectToTheOriginCheck() throws Exception {
        // No cookies: a bearer header carries no ambient authority, so the origin filter
        // lets the request through and the token itself decides the outcome.
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-session-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void loginIsExemptFromCsrf() throws Exception {
        String email = uniqueEmail("csrf-login");
        createUser(email, PASSWORD, "author");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk());
    }

    @Test
    void corsPreflightAllowsTheConfiguredOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void corsPreflightRejectsAnUnknownOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
    }
}
