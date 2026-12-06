package com.cms.support;

import org.junit.jupiter.api.AfterEach;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fixtures for content-type and component tests. Every schema created through the API is
 * tracked and removed afterwards; schema deletion cascades to fields and versions.
 */
public abstract class AbstractSchemaIT extends AbstractIdentityIT {

    private final List<String> createdSchemaUids = new ArrayList<>();

    protected String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    protected String trackSchema(String uid) {
        createdSchemaUids.add(uid);
        return uid;
    }

    /** Logs in as a fresh user holding a custom role with exactly these permissions. */
    protected Session loginWithPermissions(Session admin, Map<String, List<String>> permissions) throws Exception {
        String code = createRole(admin, "Schema Reader " + suffix(), permissions);
        String email = uniqueEmail("reader");
        trackUser(createUser(email, PASSWORD, code));
        return login(email, PASSWORD);
    }

    protected static Map<String, Object> field(String key, String name, String type) {
        return field(key, name, type, Map.of());
    }

    protected static Map<String, Object> field(String key, String name, String type, Map<String, Object> properties) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("key", key);
        field.put("name", name);
        field.put("type", type);
        field.putAll(properties);
        return field;
    }

    protected static Map<String, Object> schema(String uid, String name, String kind, List<Map<String, Object>> fields) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("uid", uid);
        request.put("apiId", uid);
        request.put("name", name);
        if (kind != null) {
            request.put("kind", kind);
        }
        request.put("fields", fields);
        return request;
    }

    /** Adds the schema's title field, which entry titles/revisions derive from. */
    protected static Map<String, Object> titled(Map<String, Object> schema, String titleField) {
        schema.put("titleField", titleField);
        return schema;
    }

    protected String createContentType(Session admin, Map<String, Object> request) throws Exception {
        MvcResult result = mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isCreated())
                .andReturn();
        return trackSchema(body(result).path("data").path("id").asText());
    }

    protected String createComponent(Session admin, String uid, List<Map<String, Object>> fields) throws Exception {
        Map<String, Object> request = schema(uid, uid, "Component", fields);
        MvcResult result = mockMvc.perform(authedWrite(post("/api/v1/admin/components"), admin, request))
                .andExpect(status().isCreated())
                .andReturn();
        return trackSchema(body(result).path("data").path("id").asText());
    }

    @AfterEach
    void removeSchemaFixtures() {
        for (String uid : createdSchemaUids) {
            // Entries restrict their content type; relation targets restrict each other.
            jdbcTemplate.update("""
                    delete from entry_relations r
                     using entries e, content_types ct
                     where (r.source_entry_id = e.id or r.target_entry_id = e.id)
                       and e.content_type_id = ct.id and ct.uid = ?
                    """, uid);
            jdbcTemplate.update("""
                    delete from entries e using content_types ct
                     where e.content_type_id = ct.id and ct.uid = ?
                    """, uid);
            jdbcTemplate.update("delete from content_types where uid = ?", uid);
        }
        createdSchemaUids.clear();
    }
}
