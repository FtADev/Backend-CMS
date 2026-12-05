package com.cms.integration;

import com.cms.support.AbstractIdentityIT;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Endpoint-by-role authorization matrix. Every request carries a valid session; the
 * expected status is driven only by the role's grants, so a regression in any
 * {@code @PreAuthorize} shows up here.
 */
class RbacMatrixIT extends AbstractIdentityIT {

    @Test
    void authorIsDeniedAllAdministration() throws Exception {
        Session author = sessionFor("author");

        mockMvc.perform(authed(get("/api/v1/admin/users"), author))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mockMvc.perform(authed(get("/api/v1/admin/roles"), author))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/permissions"), author))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), author, Map.of(
                        "name", "Author Attempt",
                        "email", uniqueEmail("author-attempt"),
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isForbidden());
    }

    @Test
    void editorReadsIdentityConfigurationButCannotChangeIt() throws Exception {
        Session editor = sessionFor("editor");

        mockMvc.perform(authed(get("/api/v1/admin/users"), editor))
                .andExpect(status().isOk());
        mockMvc.perform(authed(get("/api/v1/admin/roles"), editor))
                .andExpect(status().isOk());
        mockMvc.perform(authed(get("/api/v1/admin/permissions"), editor))
                .andExpect(status().isOk());

        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), editor, Map.of(
                        "name", "Editor Attempt",
                        "email", uniqueEmail("editor-attempt"),
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/roles"), editor, Map.of(
                        "name", "Editor Role Attempt",
                        "permissions", Map.of("content", List.of("read")))))
                .andExpect(status().isForbidden());
    }

    @Test
    void administratorManagesUsersAndRolesButNotSessionRevocation() throws Exception {
        Session administrator = sessionFor("administrator");
        String email = uniqueEmail("admin-created");
        String userId = body(mockMvc.perform(authedWrite(post("/api/v1/admin/users"), administrator, Map.of(
                        "name", "Admin Created",
                        "email", email,
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isCreated())
                .andReturn()).path("data").path("id").asText();
        trackUser(UUID.fromString(userId));

        mockMvc.perform(authed(get("/api/v1/admin/users"), administrator))
                .andExpect(status().isOk());
        mockMvc.perform(authed(get("/api/v1/admin/roles"), administrator))
                .andExpect(status().isOk());

        mockMvc.perform(authedWrite(post("/api/v1/admin/users/" + userId + "/revoke-sessions"),
                        administrator, Map.of()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }

    @Test
    void superAdminHasEveryIdentityPermission() throws Exception {
        Session superAdmin = superAdmin();
        String email = uniqueEmail("super-created");
        String userId = body(mockMvc.perform(authedWrite(post("/api/v1/admin/users"), superAdmin, Map.of(
                        "name", "Super Created",
                        "email", email,
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isCreated())
                .andReturn()).path("data").path("id").asText();
        trackUser(UUID.fromString(userId));

        mockMvc.perform(authed(get("/api/v1/admin/users"), superAdmin))
                .andExpect(status().isOk());
        mockMvc.perform(authed(get("/api/v1/admin/permissions"), superAdmin))
                .andExpect(status().isOk());
        mockMvc.perform(authedWrite(post("/api/v1/admin/users/" + userId + "/revoke-sessions"),
                        superAdmin, Map.of()))
                .andExpect(status().isNoContent());
    }

    @Test
    void customRoleGetsExactlyItsActionsAndImpliedReads() throws Exception {
        Session superAdmin = superAdmin();
        String roleCode = createRole(superAdmin, "Create Only", Map.of("users", List.of("create")));
        String email = uniqueEmail("custom-role");
        createUserViaApi(superAdmin, "Custom Role", email, PASSWORD, roleCode);
        Session custom = login(email, PASSWORD);

        // users:create implies users:read, so both the write and the list are allowed.
        // The role may assign itself, but nothing outside its own grants (anti-escalation).
        String createdId = body(mockMvc.perform(authedWrite(post("/api/v1/admin/users"), custom, Map.of(
                        "name", "Created By Custom",
                        "email", uniqueEmail("custom-created"),
                        "password", PASSWORD,
                        "roleId", roleCode)))
                .andExpect(status().isCreated())
                .andReturn()).path("data").path("id").asText();
        trackUser(UUID.fromString(createdId));

        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), custom, Map.of(
                        "name", "Escalation Attempt",
                        "email", uniqueEmail("custom-escalation"),
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mockMvc.perform(authed(get("/api/v1/admin/users"), custom))
                .andExpect(status().isOk());

        // No roles grant: everything else stays closed.
        mockMvc.perform(authed(get("/api/v1/admin/roles"), custom))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/permissions"), custom))
                .andExpect(status().isForbidden());
    }

    private Session sessionFor(String roleCode) throws Exception {
        String email = uniqueEmail("rbac-" + roleCode);
        trackUser(createUser(email, PASSWORD, roleCode));
        return login(email, PASSWORD);
    }
}
