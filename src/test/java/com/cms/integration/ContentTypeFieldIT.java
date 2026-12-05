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

class ContentTypeFieldIT extends AbstractSchemaIT {

    private String createBase(Session admin) throws Exception {
        String uid = "pages-" + suffix();
        createContentType(admin, schema(uid, "Pages", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("body", "Body", "Rich Text"))));
        return uid;
    }

    @Test
    void addsAFieldAndBumpsTheVersion() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types/" + uid + "/fields"), admin,
                        field("summary", "Summary", "Textarea", Map.of("maxLength", 400))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(3)))
                .andExpect(jsonPath("$.data.fields[2].key").value("summary"))
                .andExpect(jsonPath("$.data.fields[2].position").doesNotExist())
                .andExpect(jsonPath("$.data.fields[2].maxLength").value(400));
    }

    @Test
    void renamingAFieldLabelKeepsItsKeyAndDoesNotBumpTheVersion() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields/title"), admin,
                        field("title", "عنوان", "Text", Map.of("required", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.fields[0].key").value("title"))
                .andExpect(jsonPath("$.data.fields[0].name").value("عنوان"));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields[0].key").value("title"))
                .andExpect(jsonPath("$.data.fields[0].name").value("عنوان"));
    }

    @Test
    void configurationChangesBumpTheVersionAndRoundTrip() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields/body"), admin,
                        field("body", "Body", "Rich Text", Map.of("required", true, "localized", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.fields[1].required").value(true))
                .andExpect(jsonPath("$.data.fields[1].localized").value(true));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields[1].required").value(true))
                .andExpect(jsonPath("$.data.fields[1].localized").value(true));
    }

    @Test
    void fieldKeysCannotBeChanged() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields/title"), admin,
                        field("headline", "Headline", "Text", Map.of("required", true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("FIELD_KEY_IMMUTABLE"));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields[0].key").value("title"));
    }

    @Test
    void removesAFieldAndBumpsTheVersion() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + uid + "/fields/body"), admin))
                .andExpect(status().isNoContent());

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data.fields[0].key").value("title"));
    }

    @Test
    void refusesToRemoveTheTitleField() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Pages");
        update.put("titleField", "title");
        update.put("fields", List.of(field("title", "Title", "Text"), field("body", "Body", "Rich Text")));
        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, update))
                .andExpect(status().isOk());

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + uid + "/fields/title"), admin))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"));
    }

    @Test
    void replacingTheFieldListReordersAndBumpsTheVersion() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields"), admin,
                        Map.of("fields", List.of(
                                field("body", "Body", "Rich Text"),
                                field("title", "Title", "Text", Map.of("required", true))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.fields[0].key").value("body"))
                .andExpect(jsonPath("$.data.fields[1].key").value("title"));
    }

    @Test
    void rejectsDuplicateKeysWhenAddingAField() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types/" + uid + "/fields"), admin,
                        field("body", "Duplicate body", "Text")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    void unknownFieldKeysReturn404() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid + "/fields/missing"), admin,
                        field("missing", "Missing", "Text")))
                .andExpect(status().isNotFound());
        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + uid + "/fields/missing"), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void fieldEndpointsEnforceAuthenticationAndPermissions() throws Exception {
        Session admin = superAdmin();
        String uid = createBase(admin);

        mockMvc.perform(get("/api/v1/admin/content-types/" + uid + "/versions"))
                .andExpect(status().isUnauthorized());

        Session reader = loginWithPermissions(superAdmin(), Map.of("content", List.of("read")));
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types/" + uid + "/fields"), reader,
                        field("summary", "Summary", "Text")))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions"), reader))
                .andExpect(status().isForbidden());
    }
}
