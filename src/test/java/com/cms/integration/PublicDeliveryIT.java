package com.cms.integration;

import com.cms.support.AbstractEntryIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PublicDeliveryIT extends AbstractEntryIT {

    private String createPublicType(Session admin, String component) throws Exception {
        String uid = "public-articles-" + suffix();
        createContentType(admin, titled(schema(uid, "Public articles", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("slug", "Slug", "UID", Map.of("required", true)),
                field("body", "Body", "Rich Text"),
                field("secret", "Secret", "Text", Map.of("publicRead", false)),
                field("cover", "Cover", "Media", Map.of("mediaTypes", List.of("Image"))),
                field("hero", "Hero", "Component", Map.of("component", component)),
                field("sections", "Sections", "Dynamic Zone",
                        Map.of("components", List.of(component))))), "title"));
        return uid;
    }

    private String createPublicComponent(Session admin) throws Exception {
        String uid = "public-hero-" + suffix();
        createComponent(admin, uid, List.of(
                field("heading", "Heading", "Text"),
                field("body", "Body", "Rich Text")));
        return uid;
    }

    private UUID createPublished(Session admin, String type, String component, String title,
                                 String slug, UUID asset) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", title);
        data.put("slug", slug);
        data.put("body", "<p>Safe</p><script>alert('x')</script>"
                + "<img src=x onerror=alert('x')><a href=\"javascript:alert('x')\">bad</a>");
        data.put("secret", "never-public");
        data.put("cover", Map.of("id", asset.toString(), "alt", "Private cover"));
        data.put("hero", Map.of("heading", "Nested", "body", "<p>Nested safe</p><iframe src=\"x\"></iframe>"));
        data.put("sections", List.of(Map.of(
                "id", "block-1",
                "component", component,
                "fields", Map.of("heading", "Block", "body", "<script>bad()</script><p>Block safe</p>"))));
        UUID id = createEntry(admin, type, data);
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk());
        return id;
    }

    @Test
    void servesOnlyPublicFieldsPublishedSnapshotsAndSanitizedRichText() throws Exception {
        Session admin = superAdmin();
        String component = createPublicComponent(admin);
        String type = createPublicType(admin, component);
        UUID asset = createMediaAsset();
        String slug = "public-" + suffix();
        UUID id = createPublished(admin, type, component, "Public title", slug, asset);

        MvcResult first = mockMvc.perform(get("/api/v1/public/" + type + "/" + slug))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL,
                        org.hamcrest.Matchers.containsString("public")))
                .andExpect(jsonPath("$.data.id").value(id.toString()))
                .andExpect(jsonPath("$.data.type").value(type))
                .andExpect(jsonPath("$.data.data.title").value("Public title"))
                .andExpect(jsonPath("$.data.data.secret").doesNotExist())
                .andExpect(jsonPath("$.data.status").doesNotExist())
                .andExpect(jsonPath("$.data.authorId").doesNotExist())
                .andExpect(jsonPath("$.data.data.cover.url").doesNotExist())
                .andExpect(jsonPath("$.data.data.hero.heading").value("Nested"))
                .andExpect(jsonPath("$.data.data.sections[0].fields.heading").value("Block"))
                .andReturn();

        String body = first.getResponse().getContentAsString();
        assertThat(body).doesNotContain("never-public", "private/", "onerror", "javascript:",
                "<script", "<iframe");
        assertThat(body).contains("<p>Safe</p>", "Nested safe", "Block safe");

        String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotBlank();
        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug)
                        .header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, etag));

        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug).param("fields", "title"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Public title"))
                .andExpect(jsonPath("$.data.data.body").doesNotExist())
                .andExpect(jsonPath("$.data.data.secret").doesNotExist());

        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug).param("fields", "secret"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug).param("populate", "secret"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/public/" + type).param("filter[title][eq]", "Public title"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1));
        mockMvc.perform(get("/api/v1/public/" + type).param("filter[secret][eq]", "x"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/public/" + type))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].data.title").value("Public title"))
                .andExpect(jsonPath("$.data[0].data.secret").doesNotExist())
                .andExpect(jsonPath("$.meta.totalElements").value(1));
        mockMvc.perform(get("/api/v1/public/" + type).param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/public/" + type).param("sort", "createdAt,desc"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/public/" + type).param("unknown", "x"))
                .andExpect(status().isBadRequest());

        MvcResult publicTypes = mockMvc.perform(get("/api/v1/public/content-types"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItem(type)))
                .andReturn();
        assertThat(publicTypes.getResponse().getContentAsString()).doesNotContain("\"secret\"");

        // The stored publication snapshot is deliberately untouched by delivery sanitization.
        String stored = jdbcTemplate.queryForObject(
                "select published_data::text from entries where id = ?", String.class, id);
        assertThat(stored).contains("<script>", "onerror", "javascript:");

        // Editing the working copy does not change the public snapshot.
        JsonNode entry = body(mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), admin))
                .andExpect(status().isOk()).andReturn());
        long version = entry.path("data").path("version").asLong();
        Map<String, Object> update = updatePayload(version, Map.of(
                "title", "Edited title", "slug", slug, "body", "<p>Edited</p>"));
        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin, update))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Public title"));
        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/publish"), admin))
                .andExpect(status().isOk());
        MvcResult republished = mockMvc.perform(get("/api/v1/public/" + type + "/" + slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.title").value("Edited title"))
                .andReturn();
        assertThat(republished.getResponse().getHeader(HttpHeaders.ETAG)).isNotEqualTo(etag);

        mockMvc.perform(authedWrite(post("/api/v1/admin/publishing/entries/" + id + "/unpublish"), admin))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug)).andExpect(status().isNotFound());
    }

    @Test
    void hidesDraftsDisabledTypesAndArchivedContentAndAppliesLocaleFallback() throws Exception {
        Session admin = superAdmin();
        String component = createPublicComponent(admin);
        String type = createPublicType(admin, component);
        UUID asset = createMediaAsset();
        String slug = "published-" + suffix();
        createPublished(admin, type, component, "Visible", slug, asset);
        UUID draft = createEntry(admin, type, Map.of(
                "title", "Draft", "slug", "draft-" + suffix()));

        mockMvc.perform(get("/api/v1/public/" + type)).andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1));
        mockMvc.perform(get("/api/v1/public/" + type + "/draft")).andExpect(status().isNotFound());
        assertThat(draft).isNotNull();

        jdbcTemplate.update("update content_types set public_api_enabled = false where uid = ?", type);
        mockMvc.perform(get("/api/v1/public/" + type)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/public/" + type + "/" + slug)).andExpect(status().isNotFound());
        jdbcTemplate.update("update content_types set public_api_enabled = true where uid = ?", type);

        // A requested locale with no document falls back through its configured chain.
        mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), admin,
                        Map.of("code", "fr-FR", "label", "French", "direction", "ltr",
                                "fallback", "en", "enabled", true)))
                .andExpect(status().isCreated());
        try {
            mockMvc.perform(get("/api/v1/public/" + type + "/" + slug).param("locale", "fr-FR"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
                    .andExpect(jsonPath("$.data.locale").value("en"))
                    .andExpect(jsonPath("$.data.data.title").value("Visible"));
        } finally {
            jdbcTemplate.update("delete from locales where code = 'fr-FR'");
        }

        mockMvc.perform(authedWrite(delete("/api/v1/admin/entries/" + draft), admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void publicEndpointsAreAnonymousAndDoNotExposeAdminMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/public/content-types")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/public/locales")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].code", org.hamcrest.Matchers.hasItem("en")));

        Session admin = superAdmin();
        String component = createPublicComponent(admin);
        String type = createPublicType(admin, component);
        UUID asset = createMediaAsset();
        String slug = "anonymous-" + suffix();
        UUID id = createPublished(admin, type, component, "Anonymous", slug, asset);

        MvcResult result = mockMvc.perform(get("/api/v1/public/" + type + "/" + slug))
                .andExpect(status().isOk()).andReturn();
        String response = result.getResponse().getContentAsString();
        assertThat(response).doesNotContain("authorId", "createdBy", "publishedRevision",
                "entry_versions", "private/");
        assertThat(id).isNotNull();
    }
}
