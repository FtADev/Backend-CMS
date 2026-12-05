package com.cms.integration;

import com.cms.support.AbstractIdentityIT;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Authorities are loaded from the database on every request, so editing a role applies to
 * sessions that already exist — no logout, no refresh, no token change.
 */
class PermissionChangeEffectIT extends AbstractIdentityIT {

    @Test
    void revokingAndRestoringARoleGrantAppliesImmediately() throws Exception {
        Session superAdmin = superAdmin();
        String roleCode = createRole(superAdmin, "Health Reader", Map.of("settings", List.of("read")));
        String email = uniqueEmail("live-grant");
        createUserViaApi(superAdmin, "Live Grant", email, PASSWORD, roleCode);
        Session user = login(email, PASSWORD);

        mockMvc.perform(authed(get("/api/v1/admin/health"), user))
                .andExpect(status().isOk());

        // Remove the grant; the same access token must lose the permission at once.
        mockMvc.perform(authedWrite(put("/api/v1/admin/roles/" + roleCode), superAdmin, Map.of(
                        "name", "Health Reader",
                        "permissions", Map.of())))
                .andExpect(status().isOk());

        mockMvc.perform(authed(get("/api/v1/admin/health"), user))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

        // Restore it; the same session works again without a refresh.
        mockMvc.perform(authedWrite(put("/api/v1/admin/roles/" + roleCode), superAdmin, Map.of(
                        "name", "Health Reader",
                        "permissions", Map.of("settings", List.of("read")))))
                .andExpect(status().isOk());

        mockMvc.perform(authed(get("/api/v1/admin/health"), user))
                .andExpect(status().isOk());
    }
}
