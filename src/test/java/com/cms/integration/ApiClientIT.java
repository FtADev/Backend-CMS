package com.cms.integration;

import com.cms.common.util.Hashing;
import com.cms.support.AbstractPhase8IT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiClientIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/api-clients";

    @Test
    void showsTheTokenOnceAndStoresOnlyItsHash() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createClient(admin, List.of("content:read"));
        String token = created.path("token").asText();
        UUID id = UUID.fromString(created.path("id").asText());

        assertThat(token).matches("^fca_[A-Za-z0-9]{12}_[A-Za-z0-9_-]{43}$");
        assertThat(created.path("tokenPrefix").asText()).startsWith("fca_");
        assertThat(created.path("status").asText()).isEqualTo("Active");

        mockMvc.perform(as(get(BASE + "/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist());
        mockMvc.perform(as(get(BASE), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].token").doesNotExist());

        String storedHash = jdbcTemplate.queryForObject(
                "select secret_hash from api_clients where id = ?", String.class, id).trim();
        String secret = token.split("_", 3)[2];
        assertThat(storedHash).isEqualTo(Hashing.sha256Hex(secret));
        assertThat(storedHash).isNotEqualTo(token);
    }

    @Test
    void authenticatesPublicReadsAndEnforcesScopes() throws Exception {
        Session admin = superAdmin();
        String contentToken = createClient(admin, List.of("content:read")).path("token").asText();
        String settingsToken = createClient(admin, List.of("settings:read")).path("token").asText();

        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + settingsToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mockMvc.perform(get("/api/v1/public/menus/whatever")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contentToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/public/locales")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contentToken))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsInvalidExpiredInactiveAndRevokedClients() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer fca_000000000000_" + "a".repeat(43)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
                .andExpect(status().isUnauthorized());

        JsonNode created = createClient(admin, List.of("settings:read"));
        UUID id = UUID.fromString(created.path("id").asText());
        String token = created.path("token").asText();
        jdbcTemplate.update("update api_clients set expires_at = now() - interval '1 minute' where id = ?", id);
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());

        JsonNode second = createClient(admin, List.of("settings:read"));
        UUID secondId = UUID.fromString(second.path("id").asText());
        mockMvc.perform(as(patch(BASE + "/" + secondId), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"Inactive\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + second.path("token").asText()))
                .andExpect(status().isUnauthorized());

        JsonNode third = createClient(admin, List.of("settings:read"));
        UUID thirdId = UUID.fromString(third.path("id").asText());
        mockMvc.perform(as(delete(BASE + "/" + thirdId), admin)).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + third.path("token").asText()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rotationInvalidatesThePreviousTokenImmediately() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createClient(admin, List.of("settings:read"));
        UUID id = UUID.fromString(created.path("id").asText());
        String oldToken = created.path("token").asText();

        MvcResult rotated = mockMvc.perform(as(post(BASE + "/" + id + "/rotate"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").exists())
                .andReturn();
        String newToken = objectMapper.readTree(rotated.getResponse().getContentAsString())
                .at("/data/token").asText();

        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsUnknownScopesAndPastExpiry() throws Exception {
        Session admin = superAdmin();
        mockMvc.perform(as(post(BASE), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bad\",\"scopes\":[\"admin:everything\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("UNKNOWN_SCOPE"));
        mockMvc.perform(as(post(BASE), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bad\",\"scopes\":[],\"expiresAt\":\"2020-01-01T00:00:00Z\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void neverAuthenticatesAdminRoutesAndThrottlesLastUsed() throws Exception {
        Session admin = superAdmin();
        JsonNode created = createClient(admin, List.of("settings:read"));
        UUID id = UUID.fromString(created.path("id").asText());
        String token = created.path("token").asText();

        mockMvc.perform(get("/api/v1/admin/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/public/settings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andExpect(status().isOk());
        Timestamp first = jdbcTemplate.queryForObject(
                "select last_used_at from api_clients where id = ?", Timestamp.class, id);
        assertThat(first).isNotNull();

        mockMvc.perform(get("/api/v1/public/settings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andExpect(status().isOk());
        Timestamp second = jdbcTemplate.queryForObject(
                "select last_used_at from api_clients where id = ?", Timestamp.class, id);
        assertThat(second).isEqualTo(first);
    }

    @Test
    void enforcesPermissions() throws Exception {
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        Session author = sessionFor("author");
        mockMvc.perform(as(get(BASE), author)).andExpect(status().isForbidden());
        mockMvc.perform(as(post(BASE), author).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Blocked\",\"scopes\":[\"content:read\"]}"))
                .andExpect(status().isForbidden());
    }

    private JsonNode createClient(Session admin, List<String> scopes) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Client " + UUID.randomUUID().toString().substring(0, 6));
        body.put("description", "Read-only delivery");
        body.put("scopes", scopes);
        body.put("expiresAt", Instant.now().plusSeconds(86_400).toString());
        MvcResult result = mockMvc.perform(as(post(BASE), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }
}
