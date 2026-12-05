package com.cms.integration;

import com.cms.support.AbstractIdentityIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RoleManagementIT extends AbstractIdentityIT {

    @Test
    void createsACustomRoleWithItsGrants() throws Exception {
        Session admin = superAdmin();
        String code = "content-ops-" + shortId();

        MvcResult result = mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, Map.of(
                        "code", code,
                        "name", "Content Ops",
                        "description", "Runs the content pipeline",
                        "permissions", Map.of(
                                "content", List.of("read", "update"),
                                "media", List.of("read")))))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.data.id").value(code))
                .andExpect(jsonPath("$.data.name").value("Content Ops"))
                .andExpect(jsonPath("$.data.system").value(false))
                .andExpect(jsonPath("$.data.userCount").value(0))
                .andExpect(jsonPath("$.data.permissions.content").value(
                        org.hamcrest.Matchers.containsInAnyOrder("read", "update")))
                .andReturn();

        trackRole(body(result).path("data").path("id").asText());

        mockMvc.perform(authed(get("/api/v1/admin/roles/" + code), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(code))
                .andExpect(jsonPath("$.data.permissions.media[0]").value("read"));
    }

    @Test
    void derivesTheCodeFromTheNameWhenOmitted() throws Exception {
        Session admin = superAdmin();
        String name = "Desk " + shortId();

        MvcResult result = mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, Map.of(
                        "name", name,
                        "permissions", Map.of("content", List.of("read")))))
                .andExpect(status().isCreated())
                .andReturn();

        String created = body(result).path("data").path("id").asText();
        trackRole(created);
        assertThat(created).matches("^[a-z0-9][a-z0-9-]{1,63}$").startsWith("desk-");
    }

    @Test
    void rejectsDuplicateCodes() throws Exception {
        Session admin = superAdmin();
        String code = createRole(admin, "Duplicate Probe", Map.of("content", List.of("read")));

        mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, Map.of(
                        "code", code,
                        "name", "Duplicate Probe",
                        "permissions", Map.of("content", List.of("read")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_KEY"));
    }

    @Test
    void rejectsUnknownModulesAndActions() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, Map.of(
                        "name", "Broken Role",
                        "permissions", Map.of(
                                "not-a-module", List.of("read"),
                                "content", List.of("explode")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields").isArray())
                .andExpect(jsonPath("$.error.fields[*].path",
                        org.hamcrest.Matchers.hasItems("permissions.not-a-module", "permissions.content")));
    }

    @Test
    void replacesTheWholeGrantSetOnUpdate() throws Exception {
        Session admin = superAdmin();
        String code = createRole(admin, "Replace Probe", Map.of("content", List.of("read")));

        mockMvc.perform(authedWrite(put("/api/v1/admin/roles/" + code), admin, Map.of(
                        "name", "Replace Probe v2",
                        "permissions", Map.of(
                                "content", List.of("update"),
                                "users", List.of("read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Replace Probe v2"))
                .andExpect(jsonPath("$.data.permissions.content").value(
                        org.hamcrest.Matchers.contains("update")))
                .andExpect(jsonPath("$.data.permissions.content").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("read"))))
                .andExpect(jsonPath("$.data.permissions.users[0]").value("read"));
    }

    @Test
    void deletesAnUnusedCustomRole() throws Exception {
        Session admin = superAdmin();
        String code = createRole(admin, "Temporary Role", Map.of("content", List.of("read")));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/roles/" + code), admin))
                .andExpect(status().isNoContent());

        mockMvc.perform(authed(get("/api/v1/admin/roles/" + code), admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void refusesToDeleteASystemRole() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authedWrite(delete("/api/v1/admin/roles/author"), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }

    @Test
    void refusesToDeleteARoleAssignedToUsers() throws Exception {
        Session admin = superAdmin();
        String code = createRole(admin, "Assigned Role", Map.of("content", List.of("read")));
        createUserViaApi(admin, "Assigned User", uniqueEmail("assigned"), PASSWORD, code);

        mockMvc.perform(authedWrite(delete("/api/v1/admin/roles/" + code), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROLE_IN_USE"));
    }

    @Test
    void administratorCannotGrantRolesManage() throws Exception {
        String email = uniqueEmail("admin-escalation");
        trackUser(createUser(email, PASSWORD, "administrator"));
        Session admin = login(email, PASSWORD);

        mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), admin, Map.of(
                        "name", "Laundered Role",
                        "permissions", Map.of("roles", List.of("manage")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }

    @Test
    void superAdminRoleMustKeepRolesManage() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authedWrite(put("/api/v1/admin/roles/super-admin"), admin, Map.of(
                        "name", "Super Admin",
                        "permissions", Map.of("content", List.of("read")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }

    @Test
    void readersCanListButWritersNeedTheAction() throws Exception {
        String editorEmail = uniqueEmail("roles-editor");
        trackUser(createUser(editorEmail, PASSWORD, "editor"));
        Session editor = login(editorEmail, PASSWORD);

        mockMvc.perform(authed(get("/api/v1/admin/roles"), editor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), editor, Map.of(
                        "name", "Editor Attempt",
                        "permissions", Map.of("content", List.of("read")))))
                .andExpect(status().isForbidden());

        String authorEmail = uniqueEmail("roles-author");
        trackUser(createUser(authorEmail, PASSWORD, "author"));
        Session author = login(authorEmail, PASSWORD);

        mockMvc.perform(authed(get("/api/v1/admin/roles"), author))
                .andExpect(status().isForbidden());
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
