package com.cms.integration;

import com.cms.support.AbstractIdentityIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PermissionCatalogIT extends AbstractIdentityIT {

    @Test
    void anonymousCallerIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/admin/permissions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void authorWithoutRolesReadIsForbidden() throws Exception {
        String email = uniqueEmail("catalog-author");
        trackUser(createUser(email, PASSWORD, "author"));
        Session session = login(email, PASSWORD);

        mockMvc.perform(authed(get("/api/v1/admin/permissions"), session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }

    @Test
    void editorSeesTheSeededCatalog() throws Exception {
        String email = uniqueEmail("catalog-editor");
        trackUser(createUser(email, PASSWORD, "editor"));
        Session session = login(email, PASSWORD);

        MvcResult result = mockMvc.perform(authed(get("/api/v1/admin/permissions"), session))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode modules = body(result).path("data").path("modules");
        assertThat(modules.isArray()).isTrue();
        assertThat(modules.size()).isEqualTo(13);

        List<String> keys = new ArrayList<>();
        for (JsonNode module : modules) {
            assertThat(module.path("id").asText()).isNotBlank();
            assertThat(module.path("label").asText()).isNotBlank();
            for (JsonNode action : module.path("actions")) {
                keys.add(action.path("key").asText());
            }
        }
        assertThat(keys).hasSize(91);
        assertThat(keys).contains("content:read", "users:manage", "roles:manage", "settings:update");
    }
}
