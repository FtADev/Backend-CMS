package com.cms.integration;

import com.cms.support.AbstractSchemaIT;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ComponentIT extends AbstractSchemaIT {

    @Test
    void createsUpdatesListsAndDeletesAComponent() throws Exception {
        Session admin = superAdmin();
        String uid = "cta-" + suffix();
        createComponent(admin, uid, List.of(field("label", "Label", "Text", Map.of("required", true))));

        mockMvc.perform(authed(get("/api/v1/admin/components/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(uid))
                .andExpect(jsonPath("$.data.kind").value("Component"))
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/components"), admin).param("search", uid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItem(uid)));

        mockMvc.perform(authedWrite(put("/api/v1/admin/components/" + uid), admin, Map.of(
                        "name", "Call to action",
                        "fields", List.of(field("label", "Label", "Text", Map.of("required", true))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Call to action"))
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isNotFound());

        mockMvc.perform(authedWrite(delete("/api/v1/admin/components/" + uid), admin))
                .andExpect(status().isNoContent());
        mockMvc.perform(authed(get("/api/v1/admin/components/" + uid), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsDirectSelfReference() throws Exception {
        Session admin = superAdmin();
        String uid = "self-" + suffix();
        createComponent(admin, uid, List.of(field("text", "Text", "Text")));

        mockMvc.perform(authedWrite(put("/api/v1/admin/components/" + uid), admin, Map.of(
                        "name", uid,
                        "fields", List.of(field("nested", "Nested", "Component",
                                Map.of("component", uid))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("COMPONENT_CYCLE"));

        mockMvc.perform(authed(get("/api/v1/admin/components/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data.fields[0].key").value("text"));
    }

    @Test
    void rejectsIndirectCycles() throws Exception {
        Session admin = superAdmin();
        String first = "cycle-a-" + suffix();
        String second = "cycle-b-" + suffix();
        createComponent(admin, first, List.of(field("text", "Text", "Text")));
        createComponent(admin, second, List.of(
                field("first", "First", "Component", Map.of("component", first))));

        mockMvc.perform(authedWrite(put("/api/v1/admin/components/" + first), admin, Map.of(
                        "name", first,
                        "fields", List.of(field("second", "Second", "Component",
                                Map.of("component", second))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("COMPONENT_CYCLE"));
    }

    @Test
    void rejectsNestingDeeperThanFive() throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String previous = "level1-" + token;
        createComponent(admin, previous, List.of(field("text", "Text", "Text")));
        for (int level = 2; level <= 5; level++) {
            String current = "level" + level + "-" + token;
            createComponent(admin, current, List.of(field("child", "Child", "Component",
                    Map.of("component", previous))));
            previous = current;
        }

        // A content type may reference the deepest component (five levels).
        String deepest = previous;
        createContentType(admin, schema("depth-ok-" + token, "Depth OK", "Collection Type",
                List.of(field("block", "Block", "Component", Map.of("component", deepest)))));

        String sixth = "level6-" + token;
        Map<String, Object> request = schema(sixth, sixth, "Component",
                List.of(field("child", "Child", "Component", Map.of("component", deepest))));
        mockMvc.perform(authedWrite(post("/api/v1/admin/components"), admin, request))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("COMPONENT_DEPTH_EXCEEDED"));
    }

    @Test
    void reportsComponentUsageWithoutChangingIt() throws Exception {
        Session admin = superAdmin();
        String component = "seo-" + suffix();
        createComponent(admin, component, List.of(field("meta_title", "Meta title", "Text")));
        String uid = createContentType(admin, schema("usage-" + suffix(), "Usage", "Collection Type",
                List.of(
                        field("seo", "SEO", "Component", Map.of("component", component)),
                        field("blocks", "Blocks", "Dynamic Zone", Map.of("components", List.of(component))))));

        mockMvc.perform(authed(get("/api/v1/admin/components/" + component + "/usage"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.component").value(component))
                .andExpect(jsonPath("$.data.usages", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$.data.usages[*].contentType", org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is(uid))))
                .andExpect(jsonPath("$.data.usages[*].contentTypeName", org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is("Usage"))))
                .andExpect(jsonPath("$.data.usages[0].fieldName").value("SEO"))
                .andExpect(jsonPath("$.data.usages[1].fieldName").value("Blocks"))
                .andExpect(jsonPath("$.data.usages[*].mode", org.hamcrest.Matchers.containsInAnyOrder(
                        "component", "dynamic-zone")));
    }

    @Test
    void deletionGuardsProtectComponentsAndRelationTargets() throws Exception {
        Session admin = superAdmin();
        String component = "used-" + suffix();
        createComponent(admin, component, List.of(field("text", "Text", "Text")));
        createContentType(admin, schema("uses-" + suffix(), "Uses", "Collection Type",
                List.of(field("block", "Block", "Component", Map.of("component", component)))));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/components/" + component), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        String target = createContentType(admin, schema("target-" + suffix(), "Target",
                "Collection Type", List.of(field("title", "Title", "Text"))));
        createContentType(admin, schema("source-" + suffix(), "Source", "Collection Type",
                List.of(field("target", "Target", "Relation", Map.of("target", target)))));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + target), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }

    @Test
    void rejectsMissingComponentAndRelationTargets() throws Exception {
        Session admin = superAdmin();
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin,
                        schema("missing-component-" + suffix(), "Missing", "Collection Type",
                                List.of(field("block", "Block", "Component",
                                        Map.of("component", "does-not-exist"))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"));

        String content = createContentType(admin, schema("not-component-" + suffix(), "Not Component",
                "Collection Type", List.of(field("title", "Title", "Text"))));
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin,
                        schema("bad-nesting-" + suffix(), "Bad Nesting", "Collection Type",
                                List.of(field("block", "Block", "Component", Map.of("component", content))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"));
    }

    @Test
    void componentEndpointRejectsOtherKinds() throws Exception {
        Session admin = superAdmin();
        Map<String, Object> request = schema("wrong-kind-" + suffix(), "Wrong", "Collection Type",
                List.of(field("text", "Text", "Text")));

        mockMvc.perform(authedWrite(post("/api/v1/admin/components"), admin, request))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"));
    }

    @Test
    void componentEndpointsEnforceAuthenticationAndPermissions() throws Exception {
        mockMvc.perform(get("/api/v1/admin/components"))
                .andExpect(status().isUnauthorized());

        Session reader = loginWithPermissions(superAdmin(), Map.of("content", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/components"), reader))
                .andExpect(status().isForbidden());
        Map<String, Object> request = schema("denied-component-" + suffix(), "Denied", "Component",
                List.of(field("text", "Text", "Text")));
        mockMvc.perform(authedWrite(post("/api/v1/admin/components"), reader, request))
                .andExpect(status().isForbidden());
    }

    @Test
    void updatingAComponentWithAValidationErrorLeavesItUnchanged() throws Exception {
        Session admin = superAdmin();
        String uid = "unchanged-" + suffix();
        createComponent(admin, uid, List.of(field("text", "Text", "Text")));

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", uid);
        update.put("fields", List.of(field("text", "Text", "NotAFieldType")));

        mockMvc.perform(authedWrite(put("/api/v1/admin/components/" + uid), admin, update))
                .andExpect(status().isUnprocessableEntity());

        mockMvc.perform(authed(get("/api/v1/admin/components/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.fields[0].type").value("Text"));
    }
}
