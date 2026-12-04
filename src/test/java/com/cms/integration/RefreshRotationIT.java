package com.cms.integration;

import com.cms.common.util.Hashing;
import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RefreshRotationIT extends AbstractAuthIT {

    @Test
    void onlyTheHashOfTheRefreshTokenIsStored() throws Exception {
        String email = uniqueEmail("hash-only");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        Integer byHash = jdbcTemplate.queryForObject(
                "select count(*) from refresh_tokens where token_hash = ?",
                Integer.class, Hashing.sha256Hex(session.refreshToken()));
        Integer byRawValue = jdbcTemplate.queryForObject(
                "select count(*) from refresh_tokens where token_hash = ?",
                Integer.class, session.refreshToken());

        assertThat(byHash).isEqualTo(1);
        assertThat(byRawValue).isZero();
    }

    @Test
    void replayOutsideTheGraceWindowRevokesTheWholeFamily() throws Exception {
        String email = uniqueEmail("reuse");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        MvcResult rotatedResult = mockMvc.perform(refresh(session))
                .andExpect(status().isNoContent())
                .andReturn();
        Session rotated = sessionFrom(rotatedResult);

        // Move the first token outside the 10-second grace window.
        jdbcTemplate.update("""
                        update refresh_tokens set revoked_at = now() - interval '1 hour'
                         where token_hash = ?
                        """, Hashing.sha256Hex(session.refreshToken()));

        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("REFRESH_TOKEN_REUSED"));

        // The family is gone: the replacement token no longer works either.
        mockMvc.perform(refresh(rotated))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("REFRESH_TOKEN_REUSED"));

        Integer active = jdbcTemplate.queryForObject("""
                select count(*) from refresh_tokens t
                  join users u on u.id = t.user_id
                 where u.email = ? and t.revoked_at is null
                """, Integer.class, email);
        assertThat(active).isZero();
    }

    @Test
    void expiredRefreshTokenIsRejected() throws Exception {
        String email = uniqueEmail("expired");
        UUID userId = createUser(email, PASSWORD, "author");
        String rawToken = "rt_expired-" + UUID.randomUUID();

        jdbcTemplate.update("""
                        insert into refresh_tokens
                            (id, user_id, family_id, token_hash, issued_at, expires_at)
                        values (?, ?, ?, ?, now() - interval '2 days', now() - interval '1 hour')
                        """,
                UUID.randomUUID(), userId, UUID.randomUUID(), Hashing.sha256Hex(rawToken));

        Session session = new Session(null, rawToken, null);
        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("REFRESH_TOKEN_EXPIRED"));
    }

    @Test
    void concurrentRefreshYieldsExactlyOneSuccess() throws Exception {
        String email = uniqueEmail("concurrent");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = List.of(
                    executor.submit(() -> refreshStatus(session, start)),
                    executor.submit(() -> refreshStatus(session, start)));
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(20, TimeUnit.SECONDS));
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(204, 401);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from refresh_tokens t
                  join users u on u.id = t.user_id
                 where u.email = ? and t.revoked_at is null
                """, Integer.class, email)).isEqualTo(1);
    }

    private int refreshStatus(Session session, CountDownLatch start) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return mockMvc.perform(refresh(session)).andReturn().getResponse().getStatus();
    }
}
