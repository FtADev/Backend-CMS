package com.cms.integration;

import com.cms.auth.service.PasswordResetRequestedEvent;
import com.cms.auth.service.PasswordResetService;
import com.cms.common.exception.ApiException;
import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves the reset token is consumed exactly once when two requests submit it at the same
 * time. Both calls run against PostgreSQL (Testcontainers), each in its own transaction,
 * so the pessimistic row lock — not application state — is what serializes them.
 */
@RecordApplicationEvents
class PasswordResetConcurrencyIT extends AbstractAuthIT {

    @Autowired
    private PasswordResetService passwordResets;

    @Autowired
    private ApplicationEvents applicationEvents;

    @Test
    void concurrentResetsWithTheSameTokenSucceedExactlyOnce() throws Exception {
        String email = uniqueEmail("reset-race");
        UUID userId = createUser(email, PASSWORD, "author");
        String rawToken = requestResetToken(email);

        int racers = 2;
        CyclicBarrier startTogether = new CyclicBarrier(racers);
        ExecutorService pool = Executors.newFixedThreadPool(racers);
        try {
            List<Future<Integer>> outcomes = new ArrayList<>();
            for (int i = 0; i < racers; i++) {
                outcomes.add(pool.submit(() -> resetAfterBarrier(startTogether, rawToken)));
            }

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> outcome : outcomes) {
                statuses.add(outcome.get(30, TimeUnit.SECONDS));
            }

            assertThat(statuses)
                    .as("one reset succeeds (204) and the other is rejected as an invalid token (400)")
                    .containsExactlyInAnyOrder(204, 400);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from password_reset_tokens where user_id = ?", Integer.class, userId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from password_reset_tokens
                 where user_id = ? and used_at is not null
                """, Integer.class, userId)).isEqualTo(1);

        assertThat(loginRequest(email, PASSWORD).getResponse().getStatus()).isEqualTo(401);
        assertThat(loginRequest(email, NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    private int resetAfterBarrier(CyclicBarrier barrier, String rawToken) throws Exception {
        barrier.await(20, TimeUnit.SECONDS);
        try {
            passwordResets.resetPassword(rawToken, NEW_PASSWORD);
            return 204;
        } catch (ApiException ex) {
            return ex.getCode().getStatus().value();
        }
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
}
