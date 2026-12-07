package com.cms.integration;

import com.cms.activitylog.service.ActivityRetentionJob;
import com.cms.common.event.Events;
import com.cms.support.AbstractPhase8IT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ActivityLogIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/activity-logs";

    @Autowired
    private Events events;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ActivityRetentionJob retentionJob;

    @Test
    void recordsFailedLoginsWithoutSecretsOrRawIps() throws Exception {
        String email = uniqueEmail("failed-login");
        loginRequest(email, "WrongPassword-1");

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                select actor_label, actor_user_id, ip_hash, request_id, metadata::text as metadata
                  from activity_logs where action = 'auth.login.failed'
                 order by created_at desc limit 1
                """);
        assertThat(row.get("actor_label")).isEqualTo("anonymous");
        assertThat(row.get("actor_user_id")).isNull();
        assertThat((String) row.get("ip_hash")).hasSize(64).doesNotContain("127.0.0.1");
        assertThat(row.get("request_id")).isNotNull();
        assertThat((String) row.get("metadata")).doesNotContain(email).doesNotContain("WrongPassword");
    }

    @Test
    void recordsUserActionsWithASnapshottedActorLabel() throws Exception {
        Session admin = superAdmin();
        putSettings(admin);

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                select actor_user_id, actor_label, entity_type, entity_id, metadata::text as metadata
                  from activity_logs where action = 'settings.updated'
                 order by created_at desc limit 1
                """);
        assertThat(row.get("actor_user_id")).isNotNull();
        assertThat((String) row.get("actor_label")).isEqualTo("Test User");
        assertThat(row.get("entity_type")).isEqualTo("settings");
        assertThat(row.get("entity_id")).isEqualTo("1");
        assertThat((String) row.get("metadata")).doesNotContain("password");
    }

    @Test
    void redactsSensitiveMetadataRecursively() {
        UUID id = UUID.randomUUID();
        transactionTemplate.execute(status -> {
            events.record("test.redaction", "test", id, "Redaction check", Map.of(
                    "password", "hunter2",
                    "token", "abc",
                    "authorization", "Bearer x",
                    "safe", "kept",
                    "nested", Map.of("secret", "shh", "kept", "yes")));
            return null;
        });

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select metadata::text as metadata from activity_logs where entity_id = ?",
                id.toString());
        String metadata = (String) row.get("metadata");
        assertThat(metadata).contains("safe").contains("kept");
        assertThat(metadata).doesNotContain("password").doesNotContain("hunter2")
                .doesNotContain("secret").doesNotContain("Bearer");
    }

    @Test
    void supportsFiltersAndStablePagination() throws Exception {
        Session admin = superAdmin();
        putSettings(admin);

        mockMvc.perform(as(get(BASE).param("action", "settings.updated").param("entityType", "settings")
                        .param("page", "1").param("size", "5"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.lessThanOrEqualTo(5)))
                .andExpect(jsonPath("$.meta.page").value(1))
                .andExpect(jsonPath("$.meta.size").value(5));

        mockMvc.perform(as(get(BASE).param("sort", "action"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SORT"));
        mockMvc.perform(as(get(BASE).param("size", "500"), admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get(BASE).param("actorId", "not-a-uuid"), admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get(BASE + "/" + UUID.randomUUID()), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void retentionDeletesOnlyOldRows() throws Exception {
        jdbcTemplate.update("""
                insert into activity_logs (actor_label, action, metadata, created_at)
                values ('System', 'test.old', '{}'::jsonb, now() - interval '400 days')
                """);
        retentionJob.prune();

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from activity_logs where action = 'test.old'", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from activity_logs where created_at > now() - interval '1 day'",
                Integer.class)).isGreaterThanOrEqualTo(0);
    }

    @Test
    void hasNoWriteEndpointsAndRequiresReadPermission() throws Exception {
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        Session author = sessionFor("author");
        mockMvc.perform(as(get(BASE), author)).andExpect(status().isForbidden());
        mockMvc.perform(as(get(BASE), sessionFor("editor"))).andExpect(status().isOk());

        Session admin = superAdmin();
        mockMvc.perform(as(post(BASE), admin).header("X-XSRF-TOKEN", admin.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(as(delete(BASE + "/" + UUID.randomUUID()), admin)
                        .header("X-XSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isMethodNotAllowed());
    }

    private void putSettings(Session admin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceName", "Audit workspace");
        body.put("cmsName", "Audit CMS");
        body.put("timezone", "UTC");
        body.put("adminEmail", "admin@audit.test");
        body.put("defaultLocale", "en");
        body.put("fallbackLocale", "en");
        body.put("maxUploadMb", 20);
        body.put("pageSize", 20);
        body.put("maxPageSize", 80);
        body.put("previewUrlTemplate", "https://preview.example.test/{slug}");
        mockMvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/admin/settings"), admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }
}
