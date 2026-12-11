package com.cms.integration;

import com.cms.contenttype.service.EntryUsagePort;
import com.cms.entry.service.FieldValueValidator;
import com.cms.support.AbstractEntryIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EntryIT extends AbstractEntryIT {

    @Autowired
    private FieldValueValidator validator;

    @Autowired
    private EntryUsagePort entryUsage;

    private String createAuthors(Session admin) throws Exception {
        String uid = "authors-" + suffix();
        createContentType(admin, titled(schema(uid, "Authors", "Collection Type", List.of(
                field("full_name", "Full name", "Text", Map.of("required", true)))), "full_name"));
        return uid;
    }

    private UUID createAuthor(Session admin, String uid, String name) throws Exception {
        return createEntry(admin, uid, Map.of("full_name", name));
    }

    private String createArticles(Session admin, String authorsUid) throws Exception {
        String uid = "articles-" + suffix();
        createContentType(admin, titled(schema(uid, "Articles", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true, "localized", true)),
                field("slug", "Slug", "UID", Map.of("required", true)),
                field("body", "Body", "Rich Text"),
                field("author", "Author", "Relation",
                        Map.of("target", authorsUid, "cardinality", "many")),
                field("cover", "Cover", "Media", Map.of("mediaTypes", List.of("Image"))),
                field("gallery", "Gallery", "Multiple Media"))), "title"));
        return uid;
    }

    private String createAllTypesSchema(Session admin, String authorsUid, String componentUid)
            throws Exception {
        String uid = "all-types-" + suffix();
        List<Map<String, Object>> fields = List.of(
                field("title", "Title", "Text", Map.of("required", true, "localized", true)),
                field("summary", "Summary", "Textarea"),
                field("body", "Body", "Rich Text"),
                field("count", "Count", "Number", Map.of("min", 0, "max", 100)),
                field("price", "Price", "Decimal",
                        Map.of("min", 0, "max", 10000, "precision", 2)),
                field("featured", "Featured", "Boolean"),
                field("publish_date", "Publish date", "Date"),
                field("starts_at", "Starts at", "DateTime"),
                field("email", "Email", "Email"),
                field("website", "Website", "URL"),
                field("accent", "Accent", "Color"),
                field("status", "Status", "Select", Map.of("options", List.of("Draft", "Live"))),
                field("tags", "Tags", "Multi-select", Map.of("options", List.of("Design", "Tech"))),
                field("level", "Level", "Radio", Map.of("options", List.of("Basic", "Pro"))),
                field("channels", "Channels", "Checkbox", Map.of("options", List.of("Web", "Print"))),
                field("cover", "Cover", "Media", Map.of("mediaTypes", List.of("Image"))),
                field("gallery", "Gallery", "Multiple Media"),
                field("author", "Author", "Relation",
                        Map.of("target", authorsUid, "cardinality", "one")),
                field("meta", "Meta", "JSON"),
                field("slug", "Slug", "UID", Map.of("required", true)),
                field("seo", "SEO", "Component", Map.of("component", componentUid)),
                field("sections", "Sections", "Dynamic Zone",
                        Map.of("components", List.of(componentUid))));
        createContentType(admin, titled(schema(uid, "All types", "Collection Type", fields), "title"));
        return uid;
    }

    @Test
    void rejectsMediaWhoseActualKindIsNotAllowedByTheField() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID document = createMediaAsset("DOCUMENT", "application/pdf", "pdf", null, null);

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of(
                                "title", "Wrong media kind",
                                "slug", "wrong-media-kind",
                                "cover", Map.of("id", document.toString())))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[0].path").value("data.cover.id"))
                .andExpect(jsonPath("$.error.fields[0].code").value("MEDIA_TYPE_NOT_ALLOWED"));

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entries where slug = 'wrong-media-kind'", Integer.class))
                .isZero();
    }

    @Test
    void roundTripsEveryFrontendFieldTypeIncludingPersianValues() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String component = "hero-" + suffix();
        createComponent(admin, component, List.of(
                field("heading", "Heading", "Text", Map.of("required", true)),
                field("note", "Note", "Textarea")));
        String type = createAllTypesSchema(admin, authors, component);
        UUID authorId = createAuthor(admin, authors, "نویسنده نمونه");
        UUID asset = createMediaAsset();
        UUID galleryAsset = createMediaAsset();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", "راهنمای طراحی مدرن");
        data.put("summary", "خلاصه‌ای از اصول طراحی");
        data.put("body", "<p>متن غنی فارسی</p>");
        data.put("count", 42);
        data.put("price", 19.99);
        data.put("featured", true);
        data.put("publish_date", "2026-01-02");
        data.put("starts_at", "2026-01-02T10:30:00Z");
        data.put("email", "author@example.com");
        data.put("website", "https://example.com/path");
        data.put("accent", "#AABBCC");
        data.put("status", "Live");
        data.put("tags", List.of("Design", "Tech"));
        data.put("level", "Pro");
        data.put("channels", List.of("Web"));
        data.put("cover", Map.of("id", asset.toString(), "alt", "تصویر جلد"));
        data.put("gallery", List.of(Map.of("id", galleryAsset.toString())));
        data.put("author", Map.of("id", authorId.toString(), "label", "نویسنده"));
        data.put("meta", Map.of("nested", Map.of("score", 98), "flags", List.of("a", "b")));
        data.put("slug", "modern-design-fa");
        data.put("seo", Map.of("heading", "عنوان سئو", "note", "یادداشت"));
        data.put("sections", List.of(Map.of(
                "id", "block-1",
                "component", component,
                "fields", Map.of("heading", "بلوک اول"))));

        UUID id = createEntry(admin, type, data);

        MvcResult result = mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value(type))
                .andExpect(jsonPath("$.data.title").value("راهنمای طراحی مدرن"))
                .andExpect(jsonPath("$.data.slug").value("modern-design-fa"))
                .andExpect(jsonPath("$.data.status").value("Draft"))
                .andExpect(jsonPath("$.data.locale").value("en"))
                .andExpect(jsonPath("$.data.version").value(0))
                .andReturn();

        JsonNode stored = body(result).path("data").path("data");
        assertThat(stored).isEqualTo(objectMapper.valueToTree(data));
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_media_refs where entry_id = ?", Integer.class, id))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_relations where source_entry_id = ?", Integer.class, id))
                .isEqualTo(1);

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type)
                        .param("search", "طراحی"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(id.toString()));
    }

    @Test
    void rejectsInvalidValuesWithFieldLevelErrors() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID author = createAuthor(admin, authors, "Author");

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("slug", "no-title"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("ENTRY_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[?(@.path == 'data.title')].code")
                        .value(org.hamcrest.Matchers.hasItem("REQUIRED")));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("title", 12, "slug", "bad-title"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.path == 'data.title')].code")
                        .value(org.hamcrest.Matchers.hasItem("TEXT_REQUIRED")));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("title", "Bad relation", "slug", "bad-rel",
                                "author", List.of(Map.of("id", UUID.randomUUID().toString()))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'RELATION_TARGET_NOT_FOUND')]")
                        .isNotEmpty());

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("title", "Bad media", "slug", "bad-media",
                                "cover", Map.of("id", "asset-1")))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'INVALID_MEDIA_REFERENCE')]")
                        .isNotEmpty());

        String decimalType = "prices-" + suffix();
        createContentType(admin, titled(schema(decimalType, "Prices", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("price", "Price", "Decimal", Map.of("precision", 2)),
                field("level", "Level", "Select", Map.of("options", List.of("A", "B"))))), "title"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(decimalType, "en", Map.of("title", "Precise", "price", 1.239))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'PRECISION')]").isNotEmpty());

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(decimalType, "en", Map.of("title", "Option", "level", "C"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'INVALID_OPTION')]").isNotEmpty());

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "de", Map.of("title", "Locale", "slug", "locale"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].path").value("locale"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("title", "Wrong shape", "slug", "shape",
                                "author", Map.of("id", author.toString())))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'ARRAY_REQUIRED')]").isNotEmpty());

        String limitsType = "limits-" + suffix();
        Map<String, Object> limitsSchema = schema(limitsType, "Limits", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("code", "Code", "Text", Map.of("maxLength", 5)),
                field("score", "Score", "Number", Map.of("min", 0, "max", 10))));
        limitsSchema.put("titleField", "title");
        createContentType(admin, limitsSchema);
        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(limitsType, "en", Map.of("title", "Limits",
                                "code", "abcdef", "score", 11))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'MAX_LENGTH')]").isNotEmpty())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'MAX_VALUE')]").isNotEmpty());
    }

    @Test
    void preservesUnknownAndInternalLegacyKeys() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        Map<String, Object> data = Map.of(
                "title", "Legacy",
                "slug", "legacy",
                "__legacyStatus", "Archived",
                "customField", Map.of("kept", true));
        UUID id = createEntry(admin, type, data);

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.__legacyStatus").value("Archived"))
                .andExpect(jsonPath("$.data.data.customField.kept").value(true));
    }

    @Test
    void enforcesTheDefaultEntrySizeLimit() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);

        UUID accepted = createEntry(admin, type, Map.of(
                "title", "Large but allowed",
                "slug", "large-allowed",
                "body", "x".repeat(200_000)));
        assertThat(accepted).isNotNull();

        // The default limit is 1 MiB (application.yml / CMS_MAX_ENTRY_BYTES).
        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of(
                                "title", "Too large",
                                "slug", "too-large",
                                "body", "x".repeat(1_200_000)))))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("ENTRY_TOO_LARGE"));
    }

    @Test
    void listsWithPaginationTotalsSortAndStableFiltering() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID a = createEntry(admin, type, Map.of("title", "Alpha", "slug", "alpha",
                "body", "first", "gallery", List.of(Map.of("id", createMediaAsset().toString()))));
        UUID b = createEntry(admin, type, Map.of("title", "Beta", "slug", "beta",
                "body", "second"));
        UUID c = createEntry(admin, type, Map.of("title", "Gamma", "slug", "gamma",
                "body", "third"));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type)
                        .param("page", "2")
                        .param("size", "2")
                        .param("sort", "title,asc"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(c.toString()))
                .andExpect(jsonPath("$.meta.page").value(2))
                .andExpect(jsonPath("$.meta.totalElements").value(3))
                .andExpect(jsonPath("$.meta.totalPages").value(2))
                .andExpect(jsonPath("$.meta.hasNext").value(false))
                .andExpect(jsonPath("$.meta.hasPrevious").value(true));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type)
                        .param("page", "1")
                        .param("size", "1")
                        .param("sort", "title,asc"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(a.toString()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type)
                        .param("sort", "password"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SORT"));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type)
                        .param("search", "bet"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(b.toString()));
    }

    @Test
    void filtersJsonbFieldsAndRejectsInvalidFilters() throws Exception {
        Session admin = superAdmin();
        String type = "products-filter-" + suffix();
        createContentType(admin, titled(schema(type, "Filter products", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("price", "Price", "Decimal"),
                field("tags", "Tags", "Multi-select", Map.of("options", List.of("Design", "Tech"))),
                field("featured", "Featured", "Boolean"))), "title"));
        UUID cheap = createEntry(admin, type, Map.of("title", "Cheap", "price", 50,
                "tags", List.of("Design")));
        UUID expensive = createEntry(admin, type, Map.of("title", "Expensive", "price", 150,
                "tags", List.of("Tech"), "featured", true));
        UUID missing = createEntry(admin, type, Map.of("title", "Missing", "tags", List.of()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[price][gte]", "100"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(expensive.toString()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[tags][contains]", "Design"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(cheap.toString()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[featured][eq]", "true"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(expensive.toString()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[tags][in]", "Design,Tech"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(2));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[title][ne]", "Cheap"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(2));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[price][exists]", "false"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(missing.toString()));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[missing][eq]", "x"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_FILTER"));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("filter[price][gte]", "not-a-number"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_FILTER"));

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("filter[price][gte]", "1"), admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_FILTER"));
    }

    @Test
    void maintainsRelationsMediaRefsAndReverseLookup() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID first = createAuthor(admin, authors, "First");
        UUID second = createAuthor(admin, authors, "Second");
        UUID asset = createMediaAsset();
        UUID galleryAsset = createMediaAsset();

        UUID article = createEntry(admin, type, Map.of(
                "title", "Related",
                "slug", "related",
                "author", List.of(Map.of("id", first.toString())),
                "cover", Map.of("id", asset.toString()),
                "gallery", List.of(Map.of("id", galleryAsset.toString()))));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + article + "/relations"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].targetEntryId").value(first.toString()))
                .andExpect(jsonPath("$.data[0].fieldKey").value("author"));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + first + "/references"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].entryId").value(article.toString()));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/entries/" + first), admin))
                .andExpect(status().isConflict());

        Map<String, Object> update = updatePayload(0, Map.of(
                "title", "Related",
                "slug", "related",
                "author", List.of(Map.of("id", second.toString())),
                "cover", Map.of("id", asset.toString())));
        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + article), admin, update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_relations where source_entry_id = ?", Integer.class, article))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select target_entry_id from entry_relations where source_entry_id = ?",
                UUID.class, article)).isEqualTo(second);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_media_refs where entry_id = ?", Integer.class, article))
                .isEqualTo(1);

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + first + "/references"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(0));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/entries/" + article), admin))
                .andExpect(status().isNoContent());
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_relations where source_entry_id = ?", Integer.class, article))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from entry_media_refs where entry_id = ?", Integer.class, article))
                .isZero();
        mockMvc.perform(authedWrite(delete("/api/v1/admin/entries/" + second), admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void rejectsRelationsToWrongTypeAndMissingTargets() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String products = "products-rel-" + suffix();
        createContentType(admin, titled(schema(products, "Products", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)))), "title"));
        String type = createArticles(admin, authors);
        UUID product = createEntry(admin, products, Map.of("title", "Product"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "en", Map.of("title", "Wrong", "slug", "wrong",
                                "author", List.of(Map.of("id", product.toString()))))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.fields[?(@.code == 'RELATION_TARGET_TYPE')]")
                        .isNotEmpty());
    }

    @Test
    void maintainsTranslationGroupsWithOneEntryPerLocale() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID english = createEntry(admin, type, Map.of("title", "English", "slug", "english"));

        MvcResult created = mockMvc.perform(authedWrite(
                        post("/api/v1/admin/entries/" + english + "/translations"), admin,
                        Map.of("locale", "fa-IR", "data",
                                Map.of("title", "فارسی", "slug", "farsi"))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID persian = UUID.fromString(body(created).path("data").path("id").asText());
        String group = body(created).path("data").path("translationGroupId").asText();

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + english + "/translations"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.locale == 'fa-IR')].id")
                        .value(org.hamcrest.Matchers.hasItem(persian.toString())))
                .andExpect(jsonPath("$.data[0].translationGroupId").value(group));

        mockMvc.perform(authedWrite(
                        post("/api/v1/admin/entries/" + english + "/translations"), admin,
                        Map.of("locale", "fa-IR", "data", Map.of("title", "دوباره"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_KEY"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        Map.of("type", type, "locale", "fa-IR", "translationGroupId", group,
                                "data", Map.of("title", "Group duplicate", "slug", "dup"))))
                .andExpect(status().isConflict());

        mockMvc.perform(authed(get("/api/v1/admin/entries")
                        .param("type", type).param("locale", "fa-IR"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.totalElements").value(1));
    }

    @Test
    void snapshotsRevisionsOnEveryWriteAndReadsHistory() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID id = createEntry(admin, type, Map.of("title", "First", "slug", "revision"));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/revisions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].version").value(1))
                .andExpect(jsonPath("$.data[0].status").value("Draft"));

        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin,
                        updatePayload(0, Map.of("title", "Second", "slug", "revision"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Second"))
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/revisions"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].version").value(2))
                .andExpect(jsonPath("$.data[1].version").value(1));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/revisions/1"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.data.title").value("First"));

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/revisions/99"), admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsStaleUpdatesWithConcurrentModification() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID id = createEntry(admin, type, Map.of("title", "Original", "slug", "stale"));

        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin,
                        updatePayload(0, Map.of("title", "First update", "slug", "stale"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin,
                        updatePayload(0, Map.of("title", "Stale", "slug", "stale"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));

        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin,
                        updatePayload(1, Map.of("title", "Header stale", "slug", "stale")))
                        .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isBadRequest());

        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("First update"))
                .andExpect(jsonPath("$.data.version").value(1));
    }

    @Test
    void rollsBackDocumentRevisionsRelationsAndMediaWhenAPostWriteStepFails() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID author = createAuthor(admin, authors, "Rollback author");
        UUID asset = createMediaAsset();
        UUID id = createEntry(admin, type, Map.of(
                "title", "Stable",
                "slug", "stable",
                "author", List.of(Map.of("id", author.toString())),
                "cover", Map.of("id", asset.toString())));

        UUID rejectedAsset = createMediaAsset();
        jdbcTemplate.execute("""
                create or replace function reject_entry_media() returns trigger as $$
                begin
                    if new.asset_id = '%s'::uuid then
                        raise exception 'rejected media reference' using errcode = '23514';
                    end if;
                    return new;
                end;
                $$ language plpgsql
                """.formatted(rejectedAsset));
        try {
            jdbcTemplate.execute("""
                    create trigger reject_entry_media_trigger
                    before insert on entry_media_refs
                    for each row execute function reject_entry_media()
                    """);

            mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), admin,
                            updatePayload(0, Map.of(
                                    "title", "Changed",
                                    "slug", "stable",
                                    "author", List.of(Map.of("id", author.toString())),
                                    "cover", Map.of("id", rejectedAsset.toString())))))
                    .andExpect(status().isConflict());

            mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.title").value("Stable"))
                    .andExpect(jsonPath("$.data.version").value(0))
                    .andExpect(jsonPath("$.data.data.cover.id").value(asset.toString()));
            assertThat(jdbcTemplate.queryForObject(
                    "select count(*) from entry_versions where entry_id = ?", Integer.class, id))
                    .isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "select asset_id from entry_media_refs where entry_id = ?", UUID.class, id))
                    .isEqualTo(asset);
        } finally {
            jdbcTemplate.execute("drop trigger if exists reject_entry_media_trigger on entry_media_refs");
            jdbcTemplate.execute("drop function if exists reject_entry_media()");
        }
    }

    @Test
    void realUsagePortReadsEntryAndComponentValuesFromPostgres() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID typeId = jdbcTemplate.queryForObject(
                "select id from content_types where uid = ?", UUID.class, type);
        assertThat(entryUsage.hasEntries(typeId)).isFalse();

        String component = "usage-scan-" + suffix();
        createComponent(admin, component, List.of(field("heading", "Heading", "Text")));
        String pageType = "usage-pages-" + suffix();
        createContentType(admin, titled(schema(pageType, "Usage pages", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("sections", "Sections", "Dynamic Zone",
                        Map.of("components", List.of(component))))), "title"));
        UUID pageTypeId = jdbcTemplate.queryForObject(
                "select id from content_types where uid = ?", UUID.class, pageType);
        createEntry(admin, pageType, Map.of("title", "Usage", "sections", List.of(
                Map.of("component", component, "fields", Map.of("heading", "H")))));

        assertThat(entryUsage.hasEntries(pageTypeId)).isTrue();
        assertThat(entryUsage.componentValuesExist(component)).isTrue();
        assertThat(entryUsage.componentValuesExist("never-used-" + suffix())).isFalse();
    }

    @Test
    void realUsageGuardBlocksSchemaChangesAndDeletion() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        createEntry(admin, type, Map.of("title", "Uses schema", "slug", "uses-schema"));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + type), admin, Map.of(
                        "name", "Articles",
                        "fields", List.of(
                                field("title", "Title", "Number"),
                                field("slug", "Slug", "UID"),
                                field("body", "Body", "Rich Text"),
                                field("author", "Author", "Relation",
                                        Map.of("target", authors, "cardinality", "many")),
                                field("cover", "Cover", "Media"),
                                field("gallery", "Gallery", "Multiple Media")))))
                .andExpect(status().isConflict());

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + type), admin, Map.of(
                        "name", "Articles",
                        "fields", List.of(field("title", "Title", "Text"),
                                field("slug", "Slug", "UID")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("FIELD_REMOVAL_FORBIDDEN"));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + type), admin))
                .andExpect(status().isConflict());

        String component = "guarded-" + suffix();
        createComponent(admin, component, List.of(field("heading", "Heading", "Text")));
        String pageType = "guarded-pages-" + suffix();
        createContentType(admin, titled(schema(pageType, "Guarded pages", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("sections", "Sections", "Dynamic Zone",
                        Map.of("components", List.of(component))))), "title"));
        createEntry(admin, pageType, Map.of("title", "Page", "sections", List.of(
                Map.of("component", component, "fields", Map.of("heading", "H")))));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/components/" + component), admin))
                .andExpect(status().isConflict());
    }

    @Test
    void documentsEveryEntryEndpointInOpenApi() throws Exception {
        JsonNode document = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode paths = document.path("paths");
        for (String path : List.of(
                "/api/v1/admin/entries",
                "/api/v1/admin/entries/{id}",
                "/api/v1/admin/entries/{id}/revisions",
                "/api/v1/admin/entries/{id}/revisions/{version}",
                "/api/v1/admin/entries/{id}/relations",
                "/api/v1/admin/entries/{id}/references",
                "/api/v1/admin/entries/{id}/translations")) {
            assertThat(paths.has(path)).as("OpenAPI path %s", path).isTrue();
        }
    }

    @Test
    void requiresAuthenticationAndContentPermissionsOnEveryEntryEndpoint() throws Exception {
        Session admin = superAdmin();
        String authors = createAuthors(admin);
        String type = createArticles(admin, authors);
        UUID id = createEntry(admin, type, Map.of("title", "Guard", "slug", "guard"));

        mockMvc.perform(get("/api/v1/admin/entries")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/entries/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/entries/" + id + "/revisions"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/entries/" + id + "/relations"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/entries/" + id + "/references"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/entries/" + id + "/translations"))
                .andExpect(status().isUnauthorized());

        Session restricted = loginWithPermissions(admin, Map.of("media", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/entries"), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), restricted,
                        entryPayload(type, "en", Map.of("title", "Denied", "slug", "denied"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(put("/api/v1/admin/entries/" + id), restricted,
                        updatePayload(0, Map.of("title", "Denied", "slug", "guard"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(delete("/api/v1/admin/entries/" + id), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/revisions"), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/relations"), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/references"), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authed(get("/api/v1/admin/entries/" + id + "/translations"), restricted))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/entries/" + id + "/translations"),
                        restricted, Map.of("locale", "fa-IR", "data", Map.of("title", "No"))))
                .andExpect(status().isForbidden());
    }
}
