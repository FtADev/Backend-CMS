package com.cms.integration;

import com.cms.support.AbstractAuthIT;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminHealthAuthorizationIT extends AbstractAuthIT {

    @Test
    void anonymousAccessIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/admin/health"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void authenticatedUserWithoutSettingsReadIsForbidden() throws Exception {
        String email = uniqueEmail("health-author");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(get("/api/v1/admin/health"), session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }

    @Test
    void editorHasSettingsReadAndSeesHealth() throws Exception {
        String email = uniqueEmail("health-editor");
        createUser(email, PASSWORD, "editor");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(get("/api/v1/admin/health"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UP"));
    }

    @Test
    void actuatorHealthStaysPublicAndMinimal() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void permissionChangesApplyWithoutReLogin() throws Exception {
        String email = uniqueEmail("health-grant");
        createUser(email, PASSWORD, "author");
        Session session = login(email, PASSWORD);

        mockMvc.perform(authenticated(get("/api/v1/admin/health"), session))
                .andExpect(status().isForbidden());

        grantSettingsReadToAuthorRole();
        try {
            mockMvc.perform(authenticated(get("/api/v1/admin/health"), session))
                    .andExpect(status().isOk());
        } finally {
            revokeSettingsReadFromAuthorRole();
        }

        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from role_permissions rp
                  join roles r on r.id = rp.role_id
                  join permissions p on p.id = rp.permission_id
                 where r.code = 'author' and p.module = 'settings' and p.action = 'read'
                """, Integer.class)).isZero();
    }

    private void grantSettingsReadToAuthorRole() {
        jdbcTemplate.update("""
                insert into role_permissions (role_id, permission_id)
                select r.id, p.id from roles r, permissions p
                 where r.code = 'author' and p.module = 'settings' and p.action = 'read'
                on conflict do nothing
                """);
    }

    private void revokeSettingsReadFromAuthorRole() {
        jdbcTemplate.update("""
                delete from role_permissions rp
                 using roles r, permissions p
                 where rp.role_id = r.id and rp.permission_id = p.id
                   and r.code = 'author' and p.module = 'settings' and p.action = 'read'
                """);
    }
}
