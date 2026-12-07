package com.cms.integration;

import com.cms.common.event.Events;
import com.cms.support.AbstractPhase8IT;
import com.cms.support.HttpsMockServer;
import com.cms.webhook.repository.WebhookRepository;
import com.cms.webhook.service.WebhookDeliveryWorker;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WebhookIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/webhooks";
    private static final Pattern SIGNATURE = Pattern.compile("t=(\\d+),v1=([0-9a-f]{64})");

    @Autowired
    private WebhookDeliveryWorker worker;

    @Autowired
    private WebhookRepository webhooks;

    @Autowired
    private Events events;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private HttpsMockServer server;

    @BeforeEach
    void setUp() {
        server = HttpsMockServer.start();
        jdbcTemplate.update("delete from webhook_endpoints");
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void returnsTheSecretOnceAndNeverStoresItInPlaintext() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        UUID id = UUID.fromString(created.path("id").asText());
        String secret = created.path("secret").asText();

        assertThat(secret).startsWith("whsec_");
        assertThat(created.path("secretPrefix").asText()).startsWith("whsec_");

        byte[] ciphertext = jdbcTemplate.queryForObject(
                "select secret_ciphertext from webhook_endpoints where id = ?", byte[].class, id);
        assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain("whsec_");

        mockMvc.perform(as(get(BASE), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].secret").doesNotExist())
                .andExpect(jsonPath("$.data[0].secretPrefix").exists());
        mockMvc.perform(as(get(BASE + "/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").doesNotExist());
    }

    @Test
    void signsTheExactDeliveredBytes() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        String secret = created.path("secret").asText();

        putSettings(admin);
        worker.runOnce();

        HttpsMockServer.Request request = server.lastRequest();
        assertThat(request).isNotNull();
        assertThat(request.header("x-forma-event")).isEqualTo("settings.updated");
        assertThat(request.header("x-forma-delivery")).isNotBlank();
        assertThat(request.bodyText()).contains("\"type\"").contains("settings.updated");
        assertThat(request.bodyText()).doesNotContain("adminEmail");
        assertThat(request.bodyText()).doesNotContain(secret);

        Matcher matcher = SIGNATURE.matcher(request.header("x-forma-signature"));
        assertThat(matcher.matches()).isTrue();
        long timestamp = Long.parseLong(matcher.group(1));
        assertThat(matcher.group(2)).isEqualTo(hmac(secret, timestamp, request.body()));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select succeeded, status_code, attempt, next_retry_at from webhook_deliveries where id = ?::uuid",
                request.header("x-forma-delivery"));
        assertThat(row.get("succeeded")).isEqualTo(true);
        assertThat(((Number) row.get("status_code")).intValue()).isEqualTo(200);
        assertThat(((Number) row.get("attempt")).intValue()).isEqualTo(1);
        assertThat(row.get("next_retry_at")).isNull();
    }

    @Test
    void retriesFailuresWithBackoffAndStopsAfterFiveAttempts() throws Exception {
        Session admin = superAdmin();
        createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        putSettings(admin);

        server.enqueue(500);
        worker.runOnce();
        Map<String, Object> first = latestDelivery();
        assertThat(first.get("succeeded")).isEqualTo(false);
        assertThat(((Number) first.get("status_code")).intValue()).isEqualTo(500);
        assertThat(((Number) first.get("attempt")).intValue()).isEqualTo(1);
        assertThat(first.get("next_retry_at")).isNotNull();

        for (int attempt = 2; attempt <= 5; attempt++) {
            makeDue();
            server.enqueue(attempt == 2 ? 302 : 500);
            worker.runOnce();
            Map<String, Object> row = latestDelivery();
            assertThat(((Number) row.get("attempt")).intValue()).isEqualTo(attempt);
            assertThat(row.get("succeeded")).isEqualTo(false);
            if (attempt == 2) {
                assertThat(((Number) row.get("status_code")).intValue()).isEqualTo(302);
            }
        }
        assertThat(latestDelivery().get("next_retry_at")).isNull();
    }

    @Test
    void rolledBackWorkLeavesNoDeliveryAndCommittedWorkDoes() throws Exception {
        Session admin = superAdmin();
        createWebhook(admin, server.url("/hook"), List.of("media.deleted"));
        UUID someId = UUID.randomUUID();

        transactionTemplate.execute(status -> {
            events.record("media.deleted", "media", someId, "Deleted");
            status.setRollbackOnly();
            return null;
        });
        assertThat(countDeliveries()).isZero();

        transactionTemplate.execute(status -> {
            events.record("media.deleted", "media", someId, "Deleted");
            return null;
        });
        assertThat(countDeliveries()).isEqualTo(1);
    }

    @Test
    void pendingDeliveriesAreDurableAndOneClaimSendsOnce() throws Exception {
        Session admin = superAdmin();
        createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        putSettings(admin);

        assertThat(countDeliveries()).isEqualTo(1);
        Timestamp due = jdbcTemplate.queryForObject(
                "select next_retry_at from webhook_deliveries limit 1", Timestamp.class);
        assertThat(due).isNotNull();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = pool.submit(() -> {
                await(start);
                worker.runOnce();
            });
            Future<?> second = pool.submit(() -> {
                await(start);
                worker.runOnce();
            });
            start.countDown();
            first.get();
            second.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(server.requests()).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "select succeeded from webhook_deliveries limit 1", Boolean.class)).isTrue();
    }

    @Test
    void sendsASignedPingAndSupportsRedelivery() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        UUID webhookId = UUID.fromString(created.path("id").asText());
        String secret = created.path("secret").asText();

        MvcResult tested = mockMvc.perform(as(post(BASE + "/" + webhookId + "/test"), admin))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.deliveryId").exists())
                .andReturn();
        UUID deliveryId = UUID.fromString(objectMapper
                .readTree(tested.getResponse().getContentAsString())
                .at("/data/deliveryId").asText());

        worker.runOnce();
        HttpsMockServer.Request request = server.lastRequest();
        assertThat(request.header("x-forma-event")).isEqualTo("ping");
        Matcher matcher = SIGNATURE.matcher(request.header("x-forma-signature"));
        assertThat(matcher.matches()).isTrue();
        assertThat(matcher.group(2))
                .isEqualTo(hmac(secret, Long.parseLong(matcher.group(1)), request.body()));

        MvcResult redelivered = mockMvc.perform(
                        as(post(BASE + "/deliveries/" + deliveryId + "/redeliver"), admin))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID newDelivery = UUID.fromString(objectMapper
                .readTree(redelivered.getResponse().getContentAsString())
                .at("/data/deliveryId").asText());
        assertThat(newDelivery).isNotEqualTo(deliveryId);
        assertThat(jdbcTemplate.queryForObject(
                "select parent_delivery_id from webhook_deliveries where id = ?",
                UUID.class, newDelivery)).isEqualTo(deliveryId);
    }

    @Test
    void capsHistoryAndRejectsUnsafeUrls() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createWebhook(admin, server.url("/hook"), List.of("settings.updated"));
        UUID webhookId = UUID.fromString(created.path("id").asText());

        for (int i = 0; i < 105; i++) {
            webhooks.enqueue(webhookId, "settings.updated", "{\"type\":\"settings.updated\"}", null);
        }
        webhooks.pruneHistory(webhookId, 100);
        assertThat(webhooks.countDeliveries(webhookId)).isEqualTo(100);

        mockMvc.perform(as(post(BASE), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bad\",\"url\":\"http://example.com/hook\","
                                + "\"events\":[\"content.published\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("UNSAFE_URL"));
        mockMvc.perform(as(post(BASE), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bad\",\"url\":\"" + server.url("/hook")
                                + "\",\"events\":[\"unknown.event\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("UNKNOWN_EVENT"));
    }

    @Test
    void enforcesPermissionsAndRejectsDisabledTargets() throws Exception {
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        Session author = sessionFor("author");
        mockMvc.perform(as(get(BASE), author)).andExpect(status().isForbidden());
        mockMvc.perform(as(post(BASE), author).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        Session admin = superAdmin();
        JsonNode created = createWebhook(admin, server.url("/hook"), List.of("media.deleted"));
        UUID id = UUID.fromString(created.path("id").asText());
        mockMvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch(BASE + "/" + id), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk());
        jdbcTemplate.update("insert into webhook_deliveries (webhook_id, event, payload) "
                + "values (?, 'media.deleted', '{}'::jsonb)", id);
        UUID delivery = jdbcTemplate.queryForObject(
                "select id from webhook_deliveries where webhook_id = ?", UUID.class, id);
        mockMvc.perform(as(post(BASE + "/deliveries/" + delivery + "/redeliver"), admin))
                .andExpect(status().isConflict());
    }

    private JsonNode createWebhook(Session admin, String url, List<String> events) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Endpoint " + UUID.randomUUID().toString().substring(0, 6));
        body.put("url", url);
        body.put("events", events);
        body.put("enabled", true);
        MvcResult result = mockMvc.perform(as(post(BASE), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private void putSettings(Session admin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceName", "Webhook test");
        body.put("cmsName", "Webhook CMS");
        body.put("timezone", "UTC");
        body.put("adminEmail", "admin@webhook.test");
        body.put("defaultLocale", "en");
        body.put("fallbackLocale", "en");
        body.put("maxUploadMb", 20);
        body.put("pageSize", 20);
        body.put("maxPageSize", 80);
        body.put("previewUrlTemplate", "https://preview.example.test/{slug}");
        mockMvc.perform(as(put("/api/v1/admin/settings"), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private Map<String, Object> latestDelivery() {
        return jdbcTemplate.queryForMap("""
                select succeeded, status_code, attempt, next_retry_at
                  from webhook_deliveries order by created_at desc limit 1
                """);
    }

    private void makeDue() {
        jdbcTemplate.update("update webhook_deliveries set next_retry_at = now() - interval '1 second' "
                + "where next_retry_at is not null");
    }

    private long countDeliveries() {
        Long value = jdbcTemplate.queryForObject("select count(*) from webhook_deliveries", Long.class);
        return value == null ? 0 : value;
    }

    private static String hmac(String secret, long timestamp, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        mac.update(body);
        return HexFormat.of().formatHex(mac.doFinal());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
