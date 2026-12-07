package com.cms.integration;

import com.cms.publishing.service.ManualScheduler;
import com.cms.publishing.service.PublishingService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.support.AbstractEntryIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PublishingIT extends AbstractEntryIT {

    @Autowired
    private PublishingService publishingService;

    @Autowired
    private ManualScheduler manualScheduler;

    private String createArticleType(Session admin) throws Exception {
        String uid = "publishing-articles-" + suffix();
        createContentType(admin, titled(schema(uid, "Publishing articles", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("slug", "Slug", "UID", Map.of("required", true)),
                field("body", "Body", "Rich Text"))), "title"));
        return uid;
    }

    private UUID createArticle(Session admin, String type, String title, String slug) throws Exception {
        return createEntry(admin, type, Map.of(
                "title", title,
                "slug", slug,
                "body", "<p>" + title + "</p>"));
    }

    private MvcResult transition(Session session, UUID id, String action) throws Exception {
        return mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/" + action),
                        session))
                .andReturn();
    }

    private JsonNode entry(Session session, UUID id) throws Exception {
        return body(mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), session))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void followsTheReviewWorkflowAndEnforcesSelfApproval() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);

        Session author = loginWithPermissions(admin, Map.of(
                "content", List.of("read", "create", "update", "approve"),
                "content-types", List.of("read"),
                "publishing", List.of("read")));
        UUID id = createArticle(author, type, "Review me", "review-me-" + suffix());

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/submit"), author))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("In Review"));

        // The endpoint permission allows content:approve, but the self-approval rule
        // additionally requires publishing:approve.
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/approve"), author))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

        Session editor = loginWithPermissions(admin, Map.of(
                "content", List.of("read", "approve"),
                "publishing", List.of("read", "approve")));
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/approve"), editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Published"));
    }

    @Test
    void rejectsInvalidTransitionsAndPersistsRejectionReasons() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID id = createArticle(admin, type, "Reject me", "reject-me-" + suffix());

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/approve"), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"))
                .andExpect(jsonPath("$.error.details.from").value("Draft"))
                .andExpect(jsonPath("$.error.details.to").value("Published"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/submit"), admin))
                .andExpect(status().isOk());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/submit"), admin))
                .andExpect(status().isConflict());

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/reject"), admin)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Needs a clearer headline\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Draft"))
                .andExpect(jsonPath("$.data.reviewReason").value("Needs a clearer headline"));

        assertThat(jdbcTemplate.queryForObject(
                "select review_reason from entries where id = ?", String.class, id))
                .isEqualTo("Needs a clearer headline");
    }

    @Test
    void publishesASnapshotAndKeepsItStableUntilRepublish() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID id = createArticle(admin, type, "Original", "stable-" + suffix());

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Published"))
                .andExpect(jsonPath("$.data.publishedRevision").isNumber());

        String publicPath = "/api/v1/public/" + type + "/stable-" + id.toString().substring(0, 8);
        // The slug is generated from the UID field; read it back rather than guessing.
        JsonNode published = entry(admin, id);
        String slug = published.path("data").path("slug").asText();
        publicPath = "/api/v1/public/" + type + "/" + slug;

        mockMvc.perform(get(publicPath))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Original"))
                .andExpect(jsonPath("$.data.status").doesNotExist());

        JsonNode current = entry(admin, id);
        long version = current.path("data").path("version").asLong();
        Map<String, Object> update = updatePayload(version, Map.of(
                "title", "Edited draft",
                "slug", slug,
                "body", "<p>Edited draft</p>"));
        mockMvc.perform(authedWrite(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/admin/entries/" + id), admin, update))
                .andExpect(status().isOk());

        mockMvc.perform(get(publicPath))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Original"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Published"));
        mockMvc.perform(get(publicPath))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Edited draft"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/unpublish"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Draft"));
        mockMvc.perform(get(publicPath)).andExpect(status().isNotFound());
        assertThat(jdbcTemplate.queryForObject(
                "select published_data is not null from entries where id = ?", Boolean.class, id)).isTrue();

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/archive"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Archived"));
        mockMvc.perform(get(publicPath)).andExpect(status().isNotFound());
    }

    @Test
    void schedulerPublishesOnlyDueEntriesAndCancellationWins() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID due = createArticle(admin, type, "Due", "due-" + suffix());
        UUID future = createArticle(admin, type, "Future", "future-" + suffix());
        UUID cancelled = createArticle(admin, type, "Cancelled", "cancelled-" + suffix());

        Instant futureAt = Instant.now().plusSeconds(3600);
        for (UUID id : List.of(due, future, cancelled)) {
            mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/schedule"), admin)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("scheduledAt", futureAt))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("Scheduled"));
        }
        mockMvc.perform(authedWrite(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/admin/publishing/entries/" + cancelled + "/schedule"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Draft"));

        jdbcTemplate.update("update entries set scheduled_at = now() - interval '1 minute' where id = ?", due);
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/run-scheduler"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processed").value(1));
        assertThat(jdbcTemplate.queryForObject("select status from entries where id = ?", String.class, due))
                .isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForObject("select status from entries where id = ?", String.class, future))
                .isEqualTo("SCHEDULED");
        assertThat(jdbcTemplate.queryForObject("select status from entries where id = ?", String.class, cancelled))
                .isEqualTo("DRAFT");

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/run-scheduler"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processed").value(0));
    }

    @Test
    void concurrentPublishAttemptsCreateExactlyOnePublishedRevision() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID id = createArticle(admin, type, "Race", "race-" + suffix());
        UUID actorId = jdbcTemplate.queryForObject(
                "select id from users order by created_at asc limit 1", UUID.class);
        CurrentUser actor = new CurrentUser(actorId, "race@example.test", "Race", UUID.randomUUID(),
                "super-admin", "Super Admin", 0, true,
                Set.of("content:read", "content:publish", "publishing:publish"));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = executor.submit(() -> {
                await(start);
                publishingService.publish(id, actor);
            });
            Future<?> second = executor.submit(() -> {
                await(start);
                publishingService.publish(id, actor);
            });
            start.countDown();
            first.get();
            second.get();
        } finally {
            executor.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from entry_versions where entry_id = ? and published
                """, Integer.class, id)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entries where id = ? and status = 'PUBLISHED'", Integer.class, id))
                .isEqualTo(1);
    }


    @Test
    void permitsSelfApprovalOnlyWithExplicitPublishingApproveAuthority() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        Session author = loginWithPermissions(admin, Map.of(
                "content", List.of("read", "create", "update", "approve"),
                "content-types", List.of("read"),
                "publishing", List.of("read", "approve")));
        UUID id = createArticle(author, type, "Explicit authority", "explicit-" + suffix());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/submit"), author))
                .andExpect(status().isOk());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/approve"), author))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Published"));
    }

    @Test
    void publishesIdempotentlyAndReschedulesWithoutPublishingAtTheOldTime() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID id = createArticle(admin, type, "Idempotent", "idempotent-" + suffix());

        MvcResult first = mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk()).andReturn();
        int revision = body(first).path("data").path("publishedRevision").asInt();
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.publishedRevision").value(revision));
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from entry_versions where entry_id = ? and published
                """, Integer.class, id)).isEqualTo(1);

        UUID scheduled = createArticle(admin, type, "Reschedule", "reschedule-" + suffix());
        Instant firstAt = Instant.now().plusSeconds(3600);
        Instant secondAt = Instant.now().plusSeconds(7200);
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + scheduled + "/schedule"), admin)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("scheduledAt", firstAt))))
                .andExpect(status().isOk());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + scheduled + "/schedule"), admin)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("scheduledAt", secondAt))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduledAt").isNotEmpty());
        assertThat(jdbcTemplate.queryForObject(
                "select status from entries where id = ?", String.class, scheduled)).isEqualTo("SCHEDULED");
    }

    @Test
    void schedulerFailureDoesNotBlockOtherDueEntries() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID bad = createArticle(admin, type, "Bad", "bad-due-" + suffix());
        UUID good = createArticle(admin, type, "Good", "good-due-" + suffix());
        Instant future = Instant.now().plusSeconds(3600);
        for (UUID id : List.of(bad, good)) {
            mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/schedule"), admin)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("scheduledAt", future))))
                    .andExpect(status().isOk());
        }
        jdbcTemplate.update("update entries set scheduled_at = now() - interval '2 minutes' where id = ?", bad);
        jdbcTemplate.update("update entries set scheduled_at = now() - interval '1 minute' where id = ?", good);
        jdbcTemplate.update("update entries set data = ?::jsonb where id = ?", "{\"slug\":\"bad-due\"}", bad);

        assertThat(manualScheduler.run().processed()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select status from entries where id = ?", String.class, bad))
                .isEqualTo("SCHEDULED");
        assertThat(jdbcTemplate.queryForObject("select status from entries where id = ?", String.class, good))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void publishingEndpointsRejectAnonymousAndInsufficientPermissions() throws Exception {
        UUID id = UUID.randomUUID();
        String base = "/api/v1/admin/publishing/entries/" + id;
        mockMvc.perform(post(base + "/submit").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/approve").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/reject").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/publish").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/unpublish").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/archive").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/schedule").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(delete(base + "/schedule").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/publishing/review-queue")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/publishing/scheduled")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/publishing/run-scheduler").header(HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());

        Session admin = superAdmin();
        Session reader = loginWithPermissions(admin, Map.of(
                "content", List.of("read"), "publishing", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/publishing/review-queue"), reader))
                .andExpect(status().isOk());
        mockMvc.perform(authedWrite(post(base + "/submit"), reader)).andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/run-scheduler"), reader))
                .andExpect(status().isForbidden());
    }

    @Test
    void enforcesEveryDocumentedTransitionAndRejectsAllOtherStates() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        Instant future = Instant.now().plusSeconds(3600);

        // action -> states where it is valid
        Map<String, Set<com.cms.entry.domain.EntryStatus>> valid = Map.of(
                "submit", Set.of(com.cms.entry.domain.EntryStatus.DRAFT),
                "approve", Set.of(com.cms.entry.domain.EntryStatus.IN_REVIEW),
                "reject", Set.of(com.cms.entry.domain.EntryStatus.IN_REVIEW),
                "publish", Set.of(com.cms.entry.domain.EntryStatus.DRAFT,
                        com.cms.entry.domain.EntryStatus.IN_REVIEW,
                        com.cms.entry.domain.EntryStatus.SCHEDULED,
                        com.cms.entry.domain.EntryStatus.PUBLISHED),
                "unpublish", Set.of(com.cms.entry.domain.EntryStatus.PUBLISHED),
                "archive", Set.of(com.cms.entry.domain.EntryStatus.DRAFT,
                        com.cms.entry.domain.EntryStatus.IN_REVIEW,
                        com.cms.entry.domain.EntryStatus.SCHEDULED,
                        com.cms.entry.domain.EntryStatus.PUBLISHED,
                        com.cms.entry.domain.EntryStatus.ARCHIVED),
                "schedule", Set.of(com.cms.entry.domain.EntryStatus.DRAFT,
                        com.cms.entry.domain.EntryStatus.IN_REVIEW,
                        com.cms.entry.domain.EntryStatus.SCHEDULED),
                "cancel", Set.of(com.cms.entry.domain.EntryStatus.SCHEDULED));

        for (com.cms.entry.domain.EntryStatus state : com.cms.entry.domain.EntryStatus.values()) {
            for (String action : valid.keySet()) {
                UUID id = createArticle(admin, type, state + "-" + action,
                        ("matrix-" + state + "-" + action + "-" + suffix()).toLowerCase());
                jdbcTemplate.update("""
                        update entries
                           set status = ?, scheduled_at = ?,
                               published_data = case when ? then data else null end,
                               published_at = case when ? then now() else null end,
                               published_revision = case when ? then 1 else null end
                         where id = ?
                        """, state.name(), state == com.cms.entry.domain.EntryStatus.SCHEDULED ? java.sql.Timestamp.from(future) : null,
                        state == com.cms.entry.domain.EntryStatus.PUBLISHED,
                        state == com.cms.entry.domain.EntryStatus.PUBLISHED,
                        state == com.cms.entry.domain.EntryStatus.PUBLISHED, id);

                MvcResult result = performTransition(admin, id, action, future);
                boolean expected = valid.get(action).contains(state);
                assertThat(result.getResponse().getStatus())
                        .as("%s from %s", action, state)
                        .isEqualTo(expected ? 200 : 409);
                if (!expected) {
                    assertThat(body(result).path("error").path("code").asText())
                            .as("%s from %s error code", action, state)
                            .isEqualTo("INVALID_STATUS_TRANSITION");
                }
            }
        }
    }

    private MvcResult performTransition(Session session, UUID id, String action, Instant when) throws Exception {
        String path = "/api/v1/admin/publishing/entries/" + id + "/schedule";
        if ("cancel".equals(action)) {
            return mockMvc.perform(authedWrite(delete(path), session)).andReturn();
        }
        var request = post("/api/v1/admin/publishing/entries/" + id + "/" + action);
        if ("schedule".equals(action)) {
            request.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("scheduledAt", when)));
        } else if ("reject".equals(action)) {
            request.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content("{\"reason\":\"matrix\"}");
        }
        return mockMvc.perform(authedWrite(request, session)).andReturn();
    }

    @Test
    void twoConcurrentSchedulerTicksPublishADueEntryExactlyOnce() throws Exception {
        Session admin = superAdmin();
        String type = createArticleType(admin);
        UUID id = createArticle(admin, type, "Race", "race-" + suffix());
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/schedule"), admin)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduledAt", Instant.now().plusSeconds(3600)))))
                .andExpect(status().isOk());
        jdbcTemplate.update("update entries set scheduled_at = now() - interval '1 minute' where id = ?", id);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = executor.submit(() -> {
                await(start);
                return manualScheduler.run().processed();
            });
            Future<Integer> second = executor.submit(() -> {
                await(start);
                return manualScheduler.run().processed();
            });
            start.countDown();
            assertThat(first.get() + second.get()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForObject(
                "select status from entries where id = ?", String.class, id)).isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from entry_versions where entry_id = ? and published
                """, Integer.class, id)).isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
