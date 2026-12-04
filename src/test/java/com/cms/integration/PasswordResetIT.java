package com.cms.integration;

import com.cms.auth.service.PasswordResetRequestedEvent;
import com.cms.common.util.Hashing;
import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@RecordApplicationEvents
class PasswordResetIT extends AbstractAuthIT {

    @Autowired
    private ApplicationEvents applicationEvents;

    @Test
    void unknownEmailIsAcceptedWithoutCreatingAToken() throws Exception {
        String unknownEmail = uniqueEmail("nobody");
        mockMvc.perform(post("/api/v1/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", unknownEmail))))
                .andExpect(status().isAccepted());

        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from password_reset_tokens t
                  join users u on u.id = t.user_id
                 where u.email = ?
                """, Integer.class, unknownEmail)).isZero();
    }

    @Test
    void resetChangesThePasswordAndEndsExistingSessions() throws Exception {
        String email = uniqueEmail("reset");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        String token = requestResetToken(email);

        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("token", token, "password", NEW_PASSWORD))))
                .andExpect(status().isNoContent());

        mockMvc.perform(authenticated(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));

        assertThat(loginRequest(email, PASSWORD).getResponse().getStatus()).isEqualTo(401);
        assertThat(loginRequest(email, NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void resetRevokesEveryRefreshTokenIssuedBeforeIt() throws Exception {
        String email = uniqueEmail("reset-refresh");
        UUID userId = createUser(email, PASSWORD, "author");
        Session first = login(email, PASSWORD);
        Session second = login(email, PASSWORD);

        reset(requestResetToken(email));

        for (Session session : List.of(first, second)) {
            mockMvc.perform(post("/api/v1/auth/refresh")
                            .cookie(new MockCookie("forma_rt", session.refreshToken()))
                            .header(HttpHeaders.ORIGIN, ORIGIN))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("REFRESH_TOKEN_REUSED"));
        }

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, userId)).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from refresh_tokens
                 where user_id = ? and revoked_reason = 'PASSWORD_CHANGED'
                """, Integer.class, userId)).isEqualTo(2);
    }

    @Test
    void resetTokenIsSingleUse() throws Exception {
        String email = uniqueEmail("reset-once");
        createUser(email, PASSWORD, "author");
        String token = requestResetToken(email);

        reset(token);
        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("token", token, "password", NEW_PASSWORD))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESET_TOKEN"));
    }

    @Test
    void expiredResetTokenIsRejected() throws Exception {
        String email = uniqueEmail("reset-expired");
        UUID userId = createUser(email, PASSWORD, "author");
        String rawToken = "expired-reset-" + UUID.randomUUID();

        jdbcTemplate.update("""
                        insert into password_reset_tokens (id, user_id, token_hash, expires_at)
                        values (?, ?, ?, now() - interval '1 minute')
                        """,
                UUID.randomUUID(), userId, Hashing.sha256Hex(rawToken));

        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("token", rawToken, "password", NEW_PASSWORD))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("RESET_TOKEN_EXPIRED"));
    }

    private String requestResetToken(String email) throws Exception {
        mockMvc.perform(post("/api/v1/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isAccepted());

        return applicationEvents.stream(PasswordResetRequestedEvent.class)
                .filter(event -> event.email().equals(email))
                .reduce((first, second) -> second)
                .map(PasswordResetRequestedEvent::rawToken)
                .orElseThrow(() -> new AssertionError("No reset token event was published for " + email));
    }

    private void reset(String token) throws Exception {
        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("token", token, "password", NEW_PASSWORD))))
                .andExpect(status().isNoContent());
    }
}
