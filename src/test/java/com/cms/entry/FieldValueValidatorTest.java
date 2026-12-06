package com.cms.entry;

import com.cms.common.exception.ApiException;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.dto.EntryFieldSpec;
import com.cms.contenttype.dto.EntrySchemaSpec;
import com.cms.entry.repository.EntryReferenceLookup;
import com.cms.entry.service.FieldValueValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Schema validation is a plain service; these tests call it without MockMvc. */
class FieldValueValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EntryReferenceLookup lookup = mock(EntryReferenceLookup.class);
    private final FieldValueValidator validator = new FieldValueValidator(lookup);

    @Test
    void acceptsEveryFieldTypeAndDerivesRelationAndMediaReferences() throws Exception {
        UUID author = UUID.randomUUID();
        UUID asset = UUID.randomUUID();
        when(lookup.findTypeUids(any())).thenReturn(Map.of(author, "authors"));

        EntrySchemaSpec hero = component("hero", List.of(text("heading", true)));
        EntrySchemaSpec schema = new EntrySchemaSpec(UUID.randomUUID(), "all", ContentTypeKind.COLLECTION,
                1, "title", List.of(
                text("title", true),
                field("summary", "Textarea", f -> { }),
                field("body", "Rich Text", f -> { }),
                field("count", "Number", f -> { f.put("min", new BigDecimal("0")); f.put("max", new BigDecimal("10")); }),
                field("price", "Decimal", f -> { f.put("precision", 2); f.put("max", new BigDecimal("99.99")); }),
                field("featured", "Boolean", f -> { }),
                field("publish_date", "Date", f -> { }),
                field("starts_at", "DateTime", f -> { }),
                field("email", "Email", f -> { }),
                field("website", "URL", f -> { }),
                field("accent", "Color", f -> { }),
                field("status", "Select", f -> f.put("options", List.of("Draft", "Live"))),
                field("tags", "Multi-select", f -> f.put("options", List.of("Design", "Tech"))),
                field("level", "Radio", f -> f.put("options", List.of("Basic", "Pro"))),
                field("channels", "Checkbox", f -> f.put("options", List.of("Web", "Print"))),
                field("cover", "Media", f -> f.put("mediaTypes", List.of("Image"))),
                field("gallery", "Multiple Media", f -> { }),
                field("author", "Relation", f -> { f.put("target", "authors"); f.put("cardinality", "many"); }),
                field("meta", "JSON", f -> { }),
                field("slug", "UID", f -> { }),
                field("seo", "Component", f -> f.put("component", "hero")),
                field("sections", "Dynamic Zone", f -> f.put("components", List.of("hero")))));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", "راهنمای طراحی");
        data.put("summary", "خلاصه");
        data.put("body", "<p>متن</p>");
        data.put("count", 4);
        data.put("price", 12.5);
        data.put("featured", true);
        data.put("publish_date", "2026-02-01");
        data.put("starts_at", "2026-02-01T10:00:00Z");
        data.put("email", "user@example.com");
        data.put("website", "https://example.com/a");
        data.put("accent", "#fff");
        data.put("status", "Live");
        data.put("tags", List.of("Design"));
        data.put("level", "Pro");
        data.put("channels", List.of("Web"));
        data.put("cover", Map.of("id", asset.toString()));
        data.put("gallery", List.of(Map.of("id", UUID.randomUUID().toString())));
        data.put("author", List.of(Map.of("id", author.toString())));
        data.put("meta", Map.of("any", List.of(1, 2)));
        data.put("slug", "design-fa");
        data.put("seo", Map.of("heading", "SEO"));
        data.put("sections", List.of(Map.of("component", "hero",
                "fields", Map.of("heading", "Block"))));

        FieldValueValidator.ValidationOutcome outcome = validator.validate(
                schema, objectMapper.valueToTree(data), Map.of("hero", hero));
        assertThat(outcome.relations()).hasSize(1);
        assertThat(outcome.relations().getFirst().targetEntryId()).isEqualTo(author);
        assertThat(outcome.mediaRefs()).hasSize(2);
    }

    @Test
    void reportsFieldLevelErrorsAndRejectsTheWrongRelationTarget() {
        UUID target = UUID.randomUUID();
        when(lookup.findTypeUids(any())).thenReturn(Map.of(target, "products"));
        EntrySchemaSpec schema = new EntrySchemaSpec(UUID.randomUUID(), "articles",
                ContentTypeKind.COLLECTION, 1, "title", List.of(
                text("title", true),
                field("price", "Decimal", f -> f.put("precision", 2)),
                field("level", "Select", f -> f.put("options", List.of("A", "B"))),
                field("author", "Relation", f -> f.put("target", "authors"))));

        Map<String, Object> data = Map.of(
                "price", 1.239,
                "level", "C",
                "author", Map.of("id", target.toString()));

        assertThatThrownBy(() -> validator.validate(schema, objectMapper.valueToTree(data), Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getFields()).extracting(field -> field.path())
                            .contains("data.title", "data.price", "data.level", "data.author.id");
                    assertThat(ex.getFields()).extracting(field -> field.code())
                            .contains("REQUIRED", "PRECISION", "INVALID_OPTION", "RELATION_TARGET_TYPE");
                });
    }

    @Test
    void acceptsPersianValuesAndUnknownKeysWithoutNormalizingThem() throws Exception {
        when(lookup.findTypeUids(any())).thenReturn(Map.of());
        EntrySchemaSpec schema = new EntrySchemaSpec(UUID.randomUUID(), "articles",
                ContentTypeKind.COLLECTION, 1, "title",
                List.of(text("title", true), text("slug", false)));
        Map<String, Object> data = Map.of(
                "title", "سلام دنیا",
                "slug", "سلام-دنیا",
                "__legacyStatus", "Archived",
                "unknown", Map.of("kept", true));

        validator.validate(schema, objectMapper.valueToTree(data), Map.of());
    }

    private static EntrySchemaSpec component(String uid, List<EntryFieldSpec> fields) {
        return new EntrySchemaSpec(UUID.randomUUID(), uid, ContentTypeKind.COMPONENT, 1, null, fields);
    }

    private static EntryFieldSpec text(String key, boolean required) {
        return new EntryFieldSpec(key, key, "Text", required, false, List.of(), null, null,
                null, null, null, null, null, false, null, List.of(), List.of());
    }

    private static EntryFieldSpec field(String key, String type,
                                        java.util.function.Consumer<Map<String, Object>> customizer) {
        Map<String, Object> extra = new LinkedHashMap<>();
        customizer.accept(extra);
        return new EntryFieldSpec(key, key, type, false, false,
                (List<String>) extra.getOrDefault("options", List.of()),
                (String) extra.get("target"),
                (String) extra.get("cardinality"),
                (BigDecimal) extra.get("min"),
                (BigDecimal) extra.get("max"),
                (Integer) extra.get("minLength"),
                (Integer) extra.get("maxLength"),
                (Integer) extra.get("precision"),
                Boolean.TRUE.equals(extra.get("multiple")),
                (String) extra.get("component"),
                (List<String>) extra.getOrDefault("components", List.of()),
                (List<String>) extra.getOrDefault("mediaTypes", List.of()));
    }
}
