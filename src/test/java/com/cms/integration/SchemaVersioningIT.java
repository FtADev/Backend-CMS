package com.cms.integration;

import com.cms.support.AbstractSchemaIT;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SchemaVersioningIT extends AbstractSchemaIT {

    @Test
    void structuralChangesCreateVersionsAndPreserveHistory() throws Exception {
        Session admin = superAdmin();
        String uid = "versioned-" + suffix();
        createContentType(admin, schema(uid, "Versioned", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data[0].version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions/1"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.snapshot.id").value(uid))
                .andExpect(jsonPath("$.data.snapshot.version").value(1))
                .andExpect(jsonPath("$.data.snapshot.fields", org.hamcrest.Matchers.hasSize(1)));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "Versioned",
                        "fields", List.of(
                                field("title", "Title", "Text"),
                                field("summary", "Summary", "Textarea")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$.data[0].version").value(2))
                .andExpect(jsonPath("$.data[1].version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions/1"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.snapshot.fields", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data.snapshot.fields[0].key").value("title"));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions/2"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.snapshot.fields", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$.data.snapshot.fields[1].key").value("summary"));
    }

    @Test
    void labelOnlyChangesDoNotCreateAVersion() throws Exception {
        Session admin = superAdmin();
        String uid = "labels-history-" + suffix();
        createContentType(admin, schema(uid, "Labels", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "Labels renamed",
                        "fields", List.of(field("title", "Heading", "Text")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)));
    }

    @Test
    void snapshotFailureRollsBackTheLiveSchemaChange() throws Exception {
        Session admin = superAdmin();
        String uid = "rollback-" + suffix();
        createContentType(admin, schema(uid, "Rollback", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        // Simulate an out-of-band row that makes the next snapshot insert collide.
        jdbcTemplate.update("""
                insert into content_type_versions (content_type_id, version, snapshot)
                select id, 2, '{}'::jsonb from content_types where uid = ?
                """, uid);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "Rollback",
                        "fields", List.of(
                                field("title", "Title", "Text"),
                                field("summary", "Summary", "Textarea")))))
                .andExpect(status().isConflict());

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data.fields[0].key").value("title"));
    }

    @Test
    void unknownVersionsReturn404() throws Exception {
        Session admin = superAdmin();
        String uid = "unknown-version-" + suffix();
        createContentType(admin, schema(uid, "Unknown", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions/99"), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void snapshotsAreAppendOnly() throws Exception {
        Session admin = superAdmin();
        String uid = "append-" + suffix();
        createContentType(admin, schema(uid, "Append", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        for (int index = 0; index < 3; index++) {
            mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields"), admin,
                            Map.of("fields", List.of(
                                    field("title", "Title", "Text"),
                                    field("extra_" + index, "Extra " + index, "Text")))))
                    .andExpect(status().isOk());
        }

        Integer stored = jdbcTemplate.queryForObject("""
                select count(*) from content_type_versions v
                  join content_types t on t.id = v.content_type_id
                 where t.uid = ?
                """, Integer.class, uid);
        assertThat(stored).isEqualTo(4);
    }
}
