package com.cms.integration;

import com.cms.support.AbstractSchemaIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Proves that the PostgreSQL advisory transaction lock serialises schema-graph writes:
 * two transactions that are individually valid cannot jointly commit a cycle, an
 * over-deep chain, or a dangling relation/component reference.
 */
class SchemaConcurrencyIT extends AbstractSchemaIT {

    private record Outcome(int status, JsonNode body) {
    }

    @Test
    void concurrentCrossReferencesCannotCommitACycle() throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String first = "race-a-" + token;
        String second = "race-b-" + token;
        createComponent(admin, first, List.of(field("text", "Text", "Text")));
        createComponent(admin, second, List.of(field("text", "Text", "Text")));

        List<Outcome> outcomes = runTogether(
                () -> updateComponent(admin, first, List.of(
                        field("second", "Second", "Component", Map.of("component", second)))),
                () -> updateComponent(admin, second, List.of(
                        field("first", "First", "Component", Map.of("component", first)))));

        assertThat(outcomes).extracting(Outcome::status).containsExactlyInAnyOrder(200, 422);
        Outcome rejected = rejected(outcomes);
        assertThat(rejected.body().path("error").path("code").asText()).isEqualTo("COMPONENT_CYCLE");

        Integer edges = jdbcTemplate.queryForObject("""
                select count(*) from content_type_fields f
                  join content_types ct on ct.id = f.content_type_id
                 where ct.uid in (?, ?) and f.component_uid is not null
                """, Integer.class, first, second);
        assertThat(edges).as("exactly one direction may commit").isEqualTo(1);
    }

    @Test
    void concurrentEdgesCannotJointlyExceedTheDepthLimit() throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String previous = "depth-1-" + token;
        createComponent(admin, previous, List.of(field("text", "Text", "Text")));
        for (int level = 2; level <= 4; level++) {
            String current = "depth-" + level + "-" + token;
            createComponent(admin, current, List.of(field("child", "Child", "Component",
                    Map.of("component", previous))));
            previous = current;
        }
        String deep = previous;
        String x = "depth-x-" + token;
        String y = "depth-y-" + token;
        createComponent(admin, x, List.of(field("text", "Text", "Text")));
        createComponent(admin, y, List.of(field("text", "Text", "Text")));

        List<Outcome> outcomes = runTogether(
                () -> updateComponent(admin, x, List.of(
                        field("y", "Y", "Component", Map.of("component", y)))),
                () -> updateComponent(admin, y, List.of(
                        field("deep", "Deep", "Component", Map.of("component", deep)))));

        assertThat(outcomes).extracting(Outcome::status).containsExactlyInAnyOrder(200, 422);
        assertThat(rejected(outcomes).body().path("error").path("code").asText())
                .isEqualTo("COMPONENT_DEPTH_EXCEEDED");

        Integer edges = jdbcTemplate.queryForObject("""
                select count(*) from content_type_fields f
                  join content_types ct on ct.id = f.content_type_id
                 where ct.uid in (?, ?) and f.component_uid is not null
                """, Integer.class, x, y);
        assertThat(edges).as("only one edge may commit, keeping depth <= 5").isEqualTo(1);
    }

    @Test
    void creatingARelationCannotRaceTheTargetDeletionIntoADanglingReference() throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String target = createContentType(admin, schema("race-target-" + token, "Race Target",
                "Collection Type", List.of(field("title", "Title", "Text"))));
        String source = "race-source-" + token;

        List<Outcome> outcomes = runTogether(
                () -> createContentTypeOutcome(admin, schema(source, "Race Source", "Collection Type",
                        List.of(field("target", "Target", "Relation", Map.of("target", target))))),
                () -> deleteContentTypeOutcome(admin, target));

        List<Integer> statuses = outcomes.stream().map(Outcome::status).toList();
        assertThat(statuses).as("create then delete, or delete then create")
                .isIn(List.of(201, 409), List.of(422, 204));

        Integer dangling = jdbcTemplate.queryForObject("""
                select count(*) from content_type_fields f
                 where f.target_uid is not null
                   and not exists (select 1 from content_types ct where ct.uid = f.target_uid)
                """, Integer.class);
        assertThat(dangling).as("no relation may point at a deleted target").isZero();
    }

    @Test
    void creatingAComponentReferenceCannotRaceTheComponentDeletionIntoADanglingReference()
            throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String component = "race-component-" + token;
        createComponent(admin, component, List.of(field("text", "Text", "Text")));
        String source = "race-component-user-" + token;

        List<Outcome> outcomes = runTogether(
                () -> createContentTypeOutcome(admin, schema(source, "Race Component User",
                        "Collection Type", List.of(field("block", "Block", "Component",
                        Map.of("component", component))))),
                () -> deleteComponentOutcome(admin, component));

        List<Integer> statuses = outcomes.stream().map(Outcome::status).toList();
        assertThat(statuses).as("create then delete, or delete then create")
                .isIn(List.of(201, 409), List.of(422, 204));

        Integer dangling = jdbcTemplate.queryForObject("""
                select count(*) from content_type_fields f
                 where f.component_uid is not null
                   and not exists (select 1 from content_types ct
                                    where ct.uid = f.component_uid and ct.kind = 'COMPONENT')
                """, Integer.class);
        assertThat(dangling).as("no component field may point at a deleted component").isZero();
    }

    private Outcome updateComponent(Session session, String uid, List<Map<String, Object>> fields)
            throws Exception {
        MvcResult result = mockMvc.perform(authedWrite(
                        put("/api/v1/admin/components/" + uid), session,
                        Map.of("name", uid, "fields", fields)))
                .andReturn();
        return outcome(result);
    }

    private Outcome createContentTypeOutcome(Session session, Map<String, Object> request) throws Exception {
        MvcResult result = mockMvc.perform(authedWrite(
                        post("/api/v1/admin/content-types"), session, request))
                .andReturn();
        if (result.getResponse().getStatus() == 201) {
            trackSchema(request.get("uid").toString());
        }
        return outcome(result);
    }

    private Outcome deleteContentTypeOutcome(Session session, String uid) throws Exception {
        return outcome(mockMvc.perform(authedWrite(
                        delete("/api/v1/admin/content-types/" + uid), session))
                .andReturn());
    }

    private Outcome deleteComponentOutcome(Session session, String uid) throws Exception {
        return outcome(mockMvc.perform(authedWrite(
                        delete("/api/v1/admin/components/" + uid), session))
                .andReturn());
    }

    private Outcome outcome(MvcResult result) throws Exception {
        String content = result.getResponse().getContentAsString();
        JsonNode body = content == null || content.isBlank()
                ? objectMapper.createObjectNode()
                : objectMapper.readTree(content);
        return new Outcome(result.getResponse().getStatus(), body);
    }

    private static Outcome rejected(List<Outcome> outcomes) {
        return outcomes.stream()
                .filter(outcome -> outcome.status() == 422)
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected one rejected write"));
    }

    private static <T> List<T> runTogether(Callable<T> first, Callable<T> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<T> firstFuture = pool.submit(() -> {
                ready.countDown();
                start.await();
                return first.call();
            });
            Future<T> secondFuture = pool.submit(() -> {
                ready.countDown();
                start.await();
                return second.call();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(firstFuture.get(30, TimeUnit.SECONDS), secondFuture.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }
}
