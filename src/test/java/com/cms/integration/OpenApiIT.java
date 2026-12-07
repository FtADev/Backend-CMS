package com.cms.integration;

import com.cms.support.AbstractAuthIT;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exports {@code docs/openapi.json} from the actual application document and asserts every
 * Phase 8 controller path is present. The file is generated, never hand-maintained.
 */
class OpenApiIT extends AbstractAuthIT {

    private static final List<String> REQUIRED_PATHS = List.of(
            "/api/v1/admin/menus",
            "/api/v1/admin/menus/{uid}",
            "/api/v1/admin/menus/{uid}/items",
            "/api/v1/admin/settings",
            "/api/v1/admin/api-clients",
            "/api/v1/admin/api-clients/{id}",
            "/api/v1/admin/api-clients/{id}/rotate",
            "/api/v1/admin/api-clients/{id}/scopes",
            "/api/v1/admin/webhooks",
            "/api/v1/admin/webhooks/{id}",
            "/api/v1/admin/webhooks/{id}/rotate-secret",
            "/api/v1/admin/webhooks/{id}/deliveries",
            "/api/v1/admin/webhooks/{id}/test",
            "/api/v1/admin/webhooks/deliveries/{deliveryId}/redeliver",
            "/api/v1/admin/activity-logs",
            "/api/v1/admin/activity-logs/{id}",
            "/api/v1/public/menus/{uid}",
            "/api/v1/public/settings",
            "/api/v1/public/content-types",
            "/api/v1/public/{apiId}",
            "/api/v1/public/{apiId}/{slug}",
            "/api/v1/public/locales",
            "/api/v1/auth/login",
            "/api/v1/admin/entries",
            "/api/v1/admin/content-types",
            "/api/v1/admin/media",
            "/api/v1/admin/locales",
            "/api/v1/admin/users",
            "/api/v1/admin/roles",
            "/api/v1/admin/publishing/review-queue");

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void exportsAValidDocumentContainingEveryControllerPath() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString();

        JsonNode document = objectMapper.readTree(body);
        assertThat(document.path("openapi").asText()).startsWith("3.");
        JsonNode paths = document.path("paths");
        for (String path : REQUIRED_PATHS) {
            assertThat(paths.has(path)).as("OpenAPI path %s", path).isTrue();
        }
        assertThat(body).doesNotContain("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
                .doesNotContain("test-only-insecure-jwt")
                .doesNotContain("cms_dev_password");
        assertThat(document.path("components").path("securitySchemes").has("cookieAuth")).isTrue();
        assertThat(body).contains("Required permission:")
                .contains("hasAuthority('menus:read')")
                .contains("hasAuthority('activity-logs:read')");

        Path output = Path.of("docs", "openapi.json");
        Files.writeString(output, objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsString(document));
        assertThat(Files.size(output)).isGreaterThan(1024);
    }
}
