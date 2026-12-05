package com.cms.integration;

import com.cms.support.AbstractSchemaIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ContentTypeCrudIT extends AbstractSchemaIT {

    @Test
    void roundTripsFullFieldConfiguration() throws Exception {
        Session admin = superAdmin();
        String token = suffix();
        String authors = "authors-" + token;
        String seo = "seo-" + token;
        String hero = "hero-" + token;
        String cta = "cta-" + token;
        createContentType(admin, schema(authors, "Authors", "Collection Type",
                List.of(field("name", "Name", "Text", Map.of("required", true)))));
        createComponent(admin, seo, List.of(field("meta_title", "Meta title", "Text")));
        createComponent(admin, hero, List.of(field("heading", "Heading", "Text")));
        createComponent(admin, cta, List.of(field("label", "Label", "Text")));

        String uid = "articles-" + token;
        Map<String, Object> request = schema(uid, "Articles", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of(
                        "required", true, "localized", true, "help", "Shown in lists",
                        "minLength", 3, "maxLength", 200)),
                field("category", "Category", "Select", Map.of(
                        "required", true, "options", List.of("News", "Guides"))),
                field("rating", "Rating", "Number", Map.of("min", 0, "max", 5)),
                field("price", "Price", "Decimal", Map.of("precision", 2)),
                field("cover", "Cover", "Media", Map.of("mediaTypes", List.of("Image"))),
                field("gallery", "Gallery", "Multiple Media", Map.of(
                        "multiple", true, "mediaTypes", List.of("Image", "Video"))),
                field("author", "Author", "Relation", Map.of("target", authors, "cardinality", "one")),
                field("seo", "SEO", "Component", Map.of("component", seo, "publicRead", false)),
                field("blocks", "Blocks", "Dynamic Zone", Map.of("components", List.of(hero, cta)))));
        request.put("titleField", "title");
        request.put("description", "Editorial content");
        request.put("icon", "file-text");

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.data.id").value(uid))
                .andExpect(jsonPath("$.data.api").value(uid))
                .andExpect(jsonPath("$.data.kind").value("Collection Type"))
                .andExpect(jsonPath("$.data.icon").value("file-text"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.titleField").value("title"))
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(9)))
                .andReturn();
        trackSchema(uid);

        MvcResult fetched = mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields[0].minLength").value(3))
                .andExpect(jsonPath("$.data.fields[0].maxLength").value(200))
                .andExpect(jsonPath("$.data.fields[1].options[1]").value("Guides"))
                .andExpect(jsonPath("$.data.fields[2].min").value(0))
                .andExpect(jsonPath("$.data.fields[2].max").value(5))
                .andExpect(jsonPath("$.data.fields[3].precision").value(2))
                .andExpect(jsonPath("$.data.fields[4].mediaTypes[0]").value("Image"))
                .andExpect(jsonPath("$.data.fields[5].multiple").value(true))
                .andExpect(jsonPath("$.data.fields[6].cardinality").value("one"))
                .andExpect(jsonPath("$.data.fields[6].target").value(authors))
                .andExpect(jsonPath("$.data.fields[7].component").value(seo))
                .andExpect(jsonPath("$.data.fields[7].publicRead").value(false))
                .andExpect(jsonPath("$.data.fields[8].components[0]").value(hero))
                .andExpect(jsonPath("$.data.fields[8].components[1]").value(cta))
                .andReturn();

        JsonNode data = body(fetched).path("data");
        assertThat(data.path("createdAt").asText()).isNotBlank();
        assertThat(data.path("updatedAt").asText()).isNotBlank();
        assertThat(data.path("fields").get(0).path("required").asBoolean()).isTrue();
    }

    @Test
    void createsASingleTypeAndFiltersTheListByKind() throws Exception {
        Session admin = superAdmin();
        String collection = createContentType(admin, schema("collection-" + suffix(), "Collection Probe",
                "Collection Type", List.of(field("title", "Title", "Text"))));
        String single = createContentType(admin, schema("single-" + suffix(), "Single Probe",
                "Single Type", List.of(field("heading", "Heading", "Text"))));

        mockMvc.perform(authed(get("/api/v1/admin/content-types")
                        .param("kind", "Single Type"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItem(single)))
                .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem(collection))));

        mockMvc.perform(authed(get("/api/v1/admin/content-types")
                        .param("search", single.substring(0, 12)), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItem(single)));

        mockMvc.perform(authed(get("/api/v1/admin/content-types")
                        .param("kind", "Component"), admin))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"));
    }

    @Test
    void rejectsDuplicateUidAndApiId() throws Exception {
        Session admin = superAdmin();
        String uid = createContentType(admin, schema("duplicate-" + suffix(), "Duplicate Probe",
                "Collection Type", List.of(field("title", "Title", "Text"))));

        Map<String, Object> sameUid = schema(uid, "Other Name", "Collection Type",
                List.of(field("title", "Title", "Text")));
        sameUid.put("apiId", "other-api-" + suffix());
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, sameUid))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_KEY"));

        Map<String, Object> sameApi = schema("other-uid-" + suffix(), "Other Name", "Collection Type",
                List.of(field("title", "Title", "Text")));
        sameApi.put("apiId", uid);
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, sameApi))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_KEY"));
    }

    @Test
    void rejectsDuplicateFieldKeys() throws Exception {
        Session admin = superAdmin();
        Map<String, Object> request = schema("dup-keys-" + suffix(), "Duplicate Keys", "Collection Type",
                List.of(field("title", "Title", "Text"), field("title", "Title again", "Text")));

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].path").value("fields[1].key"));
    }

    @Test
    void rejectsUnsupportedOrMalformedConfiguration() throws Exception {
        Session admin = superAdmin();
        record Case(String label, Map<String, Object> field) {
        }
        List<Case> cases = List.of(
                new Case("options on Text", field("title", "Title", "Text", Map.of("options", List.of("A")))),
                new Case("min above max", field("title", "Title", "Number", Map.of("min", 9, "max", 2))),
                new Case("unknown type", field("title", "Title", "Fancy")),
                new Case("select without options", field("title", "Title", "Select")),
                new Case("missing relation target", field("author", "Author", "Relation",
                        Map.of("target", "does-not-exist"))),
                new Case("component without target", field("hero", "Hero", "Component")),
                new Case("empty dynamic zone", field("blocks", "Blocks", "Dynamic Zone",
                        Map.of("components", List.of()))),
                new Case("precision on Text", field("title", "Title", "Text", Map.of("precision", 2))),
                new Case("mediaTypes on Text", field("title", "Title", "Text",
                        Map.of("mediaTypes", List.of("Image")))));

        for (Case testCase : cases) {
            Map<String, Object> request = schema("invalid-" + suffix(), "Invalid", "Collection Type",
                    List.of(testCase.field()));
            mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"))
                    .andExpect(jsonPath("$.error.fields").isArray());
        }
    }

    @Test
    void rejectsATitleFieldThatIsNotDefined() throws Exception {
        Session admin = superAdmin();
        Map<String, Object> request = schema("bad-title-" + suffix(), "Bad Title", "Collection Type",
                List.of(field("title", "Title", "Text")));
        request.put("titleField", "heading");

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("SCHEMA_INVALID"))
                .andExpect(jsonPath("$.error.fields[0].path").value("titleField"));
    }

    @Test
    void preservesPersianLabelsAndDescriptions() throws Exception {
        Session admin = superAdmin();
        String uid = "persian-" + suffix();
        Map<String, Object> request = schema(uid, "مقالات", "Collection Type", List.of(
                field("title", "عنوان", "Text", Map.of("help", "متن راهنما"))));
        request.put("description", "محتوای تحریریه");

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("مقالات"))
                .andExpect(jsonPath("$.data.description").value("محتوای تحریریه"))
                .andExpect(jsonPath("$.data.fields[0].name").value("عنوان"))
                .andExpect(jsonPath("$.data.fields[0].help").value("متن راهنما"));
        trackSchema(uid);

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fields[0].name").value("عنوان"));
    }

    @Test
    void labelOnlyChangesDoNotBumpTheSchemaVersion() throws Exception {
        Session admin = superAdmin();
        String uid = createContentType(admin, schema("labels-" + suffix(), "Labels", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Labels v2");
        update.put("description", "New description");
        update.put("icon", "star");
        update.put("fields", List.of(field("title", "Heading", "Text", Map.of("help", "Renamed label"))));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.name").value("Labels v2"))
                .andExpect(jsonPath("$.data.fields[0].key").value("title"))
                .andExpect(jsonPath("$.data.fields[0].name").value("Heading"));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasSize(1)));
    }

    @Test
    void uidCannotBeChangedThroughTheUpdateBody() throws Exception {
        Session admin = superAdmin();
        String uid = createContentType(admin, schema("immutable-" + suffix(), "Immutable", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Immutable");
        update.put("uid", "renamed");
        update.put("fields", List.of(field("title", "Title", "Text")));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, update))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void deletesAnUnusedContentTypeAndReturns404Afterwards() throws Exception {
        Session admin = superAdmin();
        String uid = createContentType(admin, schema("delete-" + suffix(), "Delete Probe",
                "Collection Type", List.of(field("title", "Title", "Text"))));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isNoContent());
        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void componentUidsAreNotVisibleThroughTheContentTypeEndpoints() throws Exception {
        Session admin = superAdmin();
        String component = createComponent(admin, "hidden-" + suffix(),
                List.of(field("text", "Text", "Text")));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + component), admin))
                .andExpect(status().isNotFound());
        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + component + "/versions"), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void enforcingAuthenticationAndPermissions() throws Exception {
        mockMvc.perform(get("/api/v1/admin/content-types"))
                .andExpect(status().isUnauthorized());

        Session reader = loginWithPermissions(superAdmin(), Map.of("content", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/content-types"), reader))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), reader,
                        schema("denied-" + suffix(), "Denied", "Collection Type",
                                List.of(field("title", "Title", "Text")))))
                .andExpect(status().isForbidden());
    }

    @Test
    void preservesSchemaAndFieldLegacyMetadataWithoutBumpingTheVersion() throws Exception {
        Session admin = superAdmin();
        String uid = "legacy-" + suffix();
        Map<String, Object> request = schema(uid, "Legacy", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of(
                        "legacy", Map.of("importedAs", "title", "sourceSystem", "cms-v2")))));
        request.put("legacy", Map.of("migratedFrom", "workspace-v2", "importedAt", "2026-01-15"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.legacy.migratedFrom").value("workspace-v2"))
                .andExpect(jsonPath("$.data.fields[0].legacy.importedAs").value("title"));
        trackSchema(uid);

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Legacy");
        update.put("legacy", Map.of("migratedFrom", "workspace-v3", "importedAt", "2026-02-01"));
        update.put("fields", List.of(field("title", "Title", "Text", Map.of(
                "legacy", Map.of("importedAs", "title", "sourceSystem", "cms-v3")))));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.legacy.migratedFrom").value("workspace-v3"))
                .andExpect(jsonPath("$.data.fields[0].legacy.sourceSystem").value("cms-v3"));

        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.legacy.importedAt").value("2026-02-01"))
                .andExpect(jsonPath("$.data.fields[0].legacy.importedAs").value("title"));

        // The creation snapshot keeps the legacy values as they were at version 1 creation.
        mockMvc.perform(authed(get("/api/v1/admin/content-types/" + uid + "/versions/1"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.snapshot.legacy.migratedFrom").value("workspace-v2"))
                .andExpect(jsonPath("$.data.snapshot.fields[0].legacy.sourceSystem").value("cms-v2"));
    }
}
