package com.cms.integration;

import com.cms.support.AbstractIdentityIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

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

class UserManagementIT extends AbstractIdentityIT {

    @Test
    void listsUsersWithFiltersAndPagination() throws Exception {
        Session admin = superAdmin();
        String roleCode = createRole(admin, "Listed Role", Map.of("content", List.of("read")));
        createUserViaApi(admin, "Zulu Person", uniqueEmail("list-zulu"), PASSWORD, roleCode);
        createUserViaApi(admin, "Alpha Person", uniqueEmail("list-alpha"), PASSWORD, roleCode);

        mockMvc.perform(authed(get("/api/v1/admin/users")
                        .param("roleId", roleCode)
                        .param("page", "1")
                        .param("size", "1")
                        .param("sort", "name,asc"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.page").value(1))
                .andExpect(jsonPath("$.meta.size").value(1))
                .andExpect(jsonPath("$.meta.totalElements").value(2))
                .andExpect(jsonPath("$.meta.totalPages").value(2))
                .andExpect(jsonPath("$.meta.hasNext").value(true))
                .andExpect(jsonPath("$.data[0].name").value("Alpha Person"))
                .andExpect(jsonPath("$.data[0].roleId").value(roleCode));

        mockMvc.perform(authed(get("/api/v1/admin/users")
                        .param("roleId", roleCode)
                        .param("page", "2")
                        .param("size", "1")
                        .param("sort", "name,asc"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.hasNext").value(false))
                .andExpect(jsonPath("$.data[0].name").value("Zulu Person"));

        String email = uniqueEmail("search-target");
        createUserViaApi(admin, "Searchable Person", email, PASSWORD, roleCode);

        mockMvc.perform(authed(get("/api/v1/admin/users").param("search", email.substring(0, 12)), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].email").value(email));
    }

    @Test
    void rejectsAnUnsupportedSortField() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authed(get("/api/v1/admin/users").param("sort", "passwordHash,asc"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SORT"));
    }

    @Test
    void createsAUserWithAPasswordWhoCanLogIn() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("created-user");

        MvcResult result = createUserRequest(admin, "Created User", email, PASSWORD, "author");
        UUID id = UUID.fromString(body(result).path("data").path("id").asText());
        trackUser(id);

        assertThat(body(result).path("data").path("roleId").asText()).isEqualTo("author");
        assertThat(body(result).path("data").path("active").asBoolean()).isTrue();
        assertThat(body(result).path("data").path("activationToken").isMissingNode()).isTrue();

        Session session = login(email, PASSWORD);
        mockMvc.perform(authed(get("/api/v1/auth/me"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.role.id").value("author"));
    }

    @Test
    void rejectsDuplicateEmailsUnknownRolesAndWeakPasswords() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("duplicate-user");
        createUserViaApi(admin, "First User", email, PASSWORD, "author");

        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), admin, Map.of(
                        "name", "Second User",
                        "email", email,
                        "password", PASSWORD,
                        "roleId", "author")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_KEY"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), admin, Map.of(
                        "name", "Unknown Role",
                        "email", uniqueEmail("unknown-role"),
                        "password", PASSWORD,
                        "roleId", "does-not-exist")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].path").value("roleId"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/users"), admin, Map.of(
                        "name", "Weak Password",
                        "email", uniqueEmail("weak"),
                        "password", "short",
                        "roleId", "author")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].path").value("password"));
    }

    @Test
    void createsAnUnactivatedUserAndActivatesItWithTheIssuedToken() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("invited-user");
        String newPassword = "ActivatedHorse1";

        MvcResult result = createUserRequest(admin, "Invited User", email, null, "author");
        String id = body(result).path("data").path("id").asText();
        trackUser(UUID.fromString(id));

        String activationToken = body(result).path("data").path("activationToken").asText();
        assertThat(activationToken).isNotBlank();
        assertThat(body(result).path("data").path("active").asBoolean()).isTrue();

        // The account has an unusable password until the token is consumed.
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(
                                Map.of("token", activationToken, "password", newPassword))))
                .andExpect(status().isNoContent());

        login(email, newPassword);
    }

    @Test
    void updatesProfileFields() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("profile-user");
        UUID id = createUserViaApi(admin, "Profile User", email, PASSWORD, "author");
        String newEmail = uniqueEmail("profile-renamed");

        mockMvc.perform(authedWrite(patch("/api/v1/admin/users/" + id), admin, Map.of(
                        "name", "Renamed User",
                        "email", newEmail)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Renamed User"))
                .andExpect(jsonPath("$.data.email").value(newEmail));

        mockMvc.perform(authed(get("/api/v1/admin/users/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Renamed User"))
                .andExpect(jsonPath("$.data.email").value(newEmail));
    }

    @Test
    void changingARoleInvalidatesTheAccessTokenAndRefreshPicksUpTheNewRole() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("role-change");
        UUID id = createUserViaApi(admin, "Role Change", email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authedWrite(patch("/api/v1/admin/users/" + id), admin, Map.of("roleId", "editor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roleId").value("editor"));

        mockMvc.perform(authed(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));

        MvcResult refreshed = mockMvc.perform(refresh(session))
                .andExpect(status().isNoContent())
                .andReturn();

        mockMvc.perform(authed(get("/api/v1/auth/me"), sessionFrom(refreshed)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role.id").value("editor"))
                .andExpect(jsonPath("$.data.permissions['content']").value(
                        org.hamcrest.Matchers.hasItem("publish")));
    }

    @Test
    void deactivationEndsSessionsAndBlocksLogin() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("deactivated-user");
        UUID id = createUserViaApi(admin, "Deactivated User", email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authedWrite(patch("/api/v1/admin/users/" + id), admin, Map.of("active", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));

        mockMvc.perform(authed(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void selfModificationIsForbidden() throws Exception {
        Session admin = superAdmin();
        String selfId = body(mockMvc.perform(authed(get("/api/v1/auth/me"), admin))
                .andExpect(status().isOk())
                .andReturn()).path("data").path("id").asText();

        mockMvc.perform(authedWrite(patch("/api/v1/admin/users/" + selfId), admin, Map.of("roleId", "author")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("SELF_MODIFICATION_FORBIDDEN"));

        mockMvc.perform(authedWrite(patch("/api/v1/admin/users/" + selfId), admin, Map.of("active", false)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("SELF_MODIFICATION_FORBIDDEN"));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/users/" + selfId), admin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("SELF_MODIFICATION_FORBIDDEN"));
    }

    @Test
    void deleteIsSoftAndEndsEverySession() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("deleted-user");
        UUID id = createUserViaApi(admin, "Deleted User", email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authedWrite(delete("/api/v1/admin/users/" + id), admin))
                .andExpect(status().isNoContent());

        mockMvc.perform(authed(get("/api/v1/admin/users/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));

        assertThat(jdbcTemplate.queryForObject(
                "select active from users where id = ?", Boolean.class, id)).isFalse();

        mockMvc.perform(authed(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void revokeSessionsRequiresManageAndEndsTheRefreshFamily() throws Exception {
        Session superAdmin = superAdmin();
        String email = uniqueEmail("revoked-user");
        UUID id = createUserViaApi(superAdmin, "Revoked User", email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        String adminEmail = uniqueEmail("revoke-administrator");
        trackUser(createUser(adminEmail, PASSWORD, "administrator"));
        Session administrator = login(adminEmail, PASSWORD);

        mockMvc.perform(authedWrite(post("/api/v1/admin/users/" + id + "/revoke-sessions"), administrator, Map.of()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/users/" + id + "/revoke-sessions"), superAdmin, Map.of()))
                .andExpect(status().isNoContent());

        mockMvc.perform(authed(get("/api/v1/auth/me"), session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));
        mockMvc.perform(refresh(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminIssuedResetTokenSetsANewPassword() throws Exception {
        Session admin = superAdmin();
        String email = uniqueEmail("admin-reset");
        UUID id = createUserViaApi(admin, "Admin Reset", email, PASSWORD, "author");
        String newPassword = "AdminIssuedHorse1";

        MvcResult issued = mockMvc.perform(authedWrite(post("/api/v1/admin/users/" + id + "/reset-password"),
                        admin, Map.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
                .andReturn();

        String token = body(issued).path("data").path("token").asText();
        assertThat(token).isNotBlank();

        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .content(objectMapper.writeValueAsString(Map.of("token", token, "password", newPassword))))
                .andExpect(status().isNoContent());

        login(email, newPassword);
    }

    @Test
    void unknownUserIsNotFound() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authed(get("/api/v1/admin/users/" + UUID.randomUUID()), admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void anonymousAndUnpermittedCallersGetStandardFailures() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        String email = uniqueEmail("users-author");
        trackUser(createUser(email, PASSWORD, "author"));
        Session author = login(email, PASSWORD);

        mockMvc.perform(authed(get("/api/v1/admin/users"), author))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }
}
