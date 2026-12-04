package com.cms.integration;

import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthSecurityIT extends AbstractAuthIT {

    @Test
    void fiveFailuresLockTheAccountEvenForTheCorrectPassword() throws Exception {
        String email = uniqueEmail("lockout");
        createUser(email, PASSWORD, "author");

        for (int attempt = 0; attempt < 5; attempt++) {
            org.assertj.core.api.Assertions.assertThat(loginRequest(email, "WrongPassword123")
                    .getResponse().getStatus()).isEqualTo(401);
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_TEMPORARILY_LOCKED"));
    }

    @Test
    void staleTokenVersionIsRejectedAsTokenStale() throws Exception {
        String email = uniqueEmail("stale");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        jdbcTemplate.update("""
                update users set token_version = token_version + 1 where email = ?
                """, email);

        mockMvc.perform(authenticated(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));
    }

    @Test
    void changePasswordKillsAccessTokensAndRefreshFamilies() throws Exception {
        String email = uniqueEmail("change");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", PASSWORD, "newPassword", NEW_PASSWORD))))
                .andExpect(status().isNoContent());

        mockMvc.perform(authenticated(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));

        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized());

        org.assertj.core.api.Assertions.assertThat(loginRequest(email, NEW_PASSWORD).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void changePasswordRequiresTheCurrentPassword() throws Exception {
        String email = uniqueEmail("wrong-current");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "NotThePassword1", "newPassword", NEW_PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void changePasswordEnforcesThePasswordPolicy() throws Exception {
        String email = uniqueEmail("policy");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(post("/api/v1/auth/change-password"), session)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("X-XSRF-TOKEN", session.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", PASSWORD, "newPassword", "short"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].path").value("newPassword"))
                .andExpect(jsonPath("$.error.fields[0].code").value("PASSWORD_TOO_SHORT"));
    }

    @Test
    void accessTokenInANonCookieHeaderIsNotAccepted() throws Exception {
        String email = uniqueEmail("bearer");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }
}
