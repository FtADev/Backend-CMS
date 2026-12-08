package com.cms.integration;

import com.cms.support.AbstractPhase8IT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Scope enforcement must not depend on whether rate limiting is enabled. This context
 * disables the limiter so a regression to the old "skip the whole filter" behavior is
 * visible as an anonymous 200 instead of the required 401/403.
 */
@TestPropertySource(properties = "cms.rate-limit.enabled=false")
class PublicApiAuthenticationIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/api-clients";

    @Test
    void validatesTokensAndScopesWhenRateLimitingIsDisabled() throws Exception {
        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        Session admin = superAdmin();
        String contentToken = createClient(admin, List.of("content:read"));
        String settingsToken = createClient(admin, List.of("settings:read"));

        mockMvc.perform(get("/api/v1/public/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/v1/public/settings")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + settingsToken))
                    .andExpect(status().isOk());
        }
    }

    private String createClient(Session admin, List<String> scopes) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Client " + UUID.randomUUID().toString().substring(0, 6));
        body.put("scopes", scopes);
        body.put("expiresAt", Instant.now().plusSeconds(86_400).toString());
        MvcResult result = mockMvc.perform(as(post(BASE), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode created = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data");
        return created.path("token").asText();
    }
}
