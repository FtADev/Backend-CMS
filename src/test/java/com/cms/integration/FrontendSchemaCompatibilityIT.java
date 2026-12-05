package com.cms.integration;

import com.cms.contenttype.dto.ContentTypeResponse;
import com.cms.support.AbstractSchemaIT;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Compatibility gate: a Schema copied from the frontend's {@code types/content.ts} must
 * survive an API create/read round trip with every property intact, including component
 * and relation configuration, Persian labels and publicRead.
 */
class FrontendSchemaCompatibilityIT extends AbstractSchemaIT {

    @Test
    void roundTripsTheFrontendSchemaFixture() throws Exception {
        Session admin = superAdmin();
        JsonNode fixture = objectMapper.readTree(
                new ClassPathResource("fixtures/frontend-schema.json").getInputStream());

        // Supporting schemas referenced by the fixture: one collection and three components.
        createContentType(admin, schema("authors", "Authors", "Collection Type",
                List.of(field("name", "Name", "Text"))));
        createComponent(admin, "seo", List.of(field("meta_title", "Meta title", "Text")));
        createComponent(admin, "hero", List.of(field("heading", "Heading", "Text")));
        createComponent(admin, "cta", List.of(field("label", "Label", "Text")));

        List<Map<String, Object>> fields = new ArrayList<>();
        for (JsonNode field : fixture.path("fields")) {
            fields.add(objectMapper.convertValue(field, new TypeReference<Map<String, Object>>() {
            }));
        }
        Map<String, Object> request = schema(
                fixture.path("id").asText(),
                fixture.path("name").asText(),
                fixture.path("kind").asText(),
                fields);
        request.put("apiId", fixture.path("api").asText());
        request.put("icon", fixture.path("icon").asText());
        request.put("description", fixture.path("description").asText());
        request.put("titleField", fixture.path("titleField").asText());
        request.put("legacy", objectMapper.convertValue(fixture.path("legacy"),
                new TypeReference<Map<String, String>>() {
                }));

        mockMvc.perform(authedWrite(post("/api/v1/admin/content-types"), admin, request))
                .andExpect(status().isCreated());
        trackSchema(fixture.path("id").asText());

        MvcResult fetched = mockMvc.perform(
                        authed(get("/api/v1/admin/content-types/" + fixture.path("id").asText()), admin))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = body(fetched).path("data");

        assertThat(data.path("id").asText()).isEqualTo(fixture.path("id").asText());
        assertThat(data.path("api").asText()).isEqualTo(fixture.path("api").asText());
        assertThat(data.path("name").asText()).isEqualTo(fixture.path("name").asText());
        assertThat(data.path("kind").asText()).isEqualTo(fixture.path("kind").asText());
        assertThat(data.path("icon").asText()).isEqualTo(fixture.path("icon").asText());
        assertThat(data.path("description").asText()).isEqualTo(fixture.path("description").asText());
        assertThat(data.path("titleField").asText()).isEqualTo(fixture.path("titleField").asText());
        assertThat(data.path("version").asInt()).isEqualTo(1);
        assertThat(data.path("legacy").path("migratedFrom").asText()).isEqualTo("workspace-v3");
        assertThat(data.path("legacy").path("importedAt").asText()).isEqualTo("2026-01-15T10:00:00Z");
        assertThat(data.path("fields").get(0).path("legacy").path("importedAs").asText())
                .isEqualTo("title");
        assertThat(data.path("fields").get(0).path("legacy").path("originalType").asText())
                .isEqualTo("string");
        assertThat(data.path("createdAt").asText()).isNotBlank();
        assertThat(data.path("updatedAt").asText()).isNotBlank();

        JsonNode expectedFields = fixture.path("fields");
        JsonNode actualFields = data.path("fields");
        assertThat(actualFields).hasSameSizeAs(expectedFields);
        for (int index = 0; index < expectedFields.size(); index++) {
            JsonNode expected = expectedFields.get(index);
            JsonNode actual = actualFields.get(index);
            String key = expected.path("key").asText();
            Iterator<String> names = expected.fieldNames();
            while (names.hasNext()) {
                String property = names.next();
                assertThat(actual.has(property))
                        .as("field %s is missing property %s", key, property)
                        .isTrue();
                assertSameJson("fields." + key + "." + property, expected.get(property), actual.get(property));
            }
            assertThat(actual.path("publicRead").isBoolean())
                    .as("field %s exposes the publicRead extension", key)
                    .isTrue();
        }

        // Deserialise the document into the API model and back, proving the typed shape.
        ContentTypeResponse parsed = objectMapper.readValue(data.toString(), ContentTypeResponse.class);
        assertThat(parsed.id()).isEqualTo("articles");
        assertThat(parsed.kind()).isEqualTo("Collection Type");
        assertThat(parsed.fields()).hasSameSizeAs(expectedFields);
        assertThat(parsed.legacy()).containsEntry("migratedFrom", "workspace-v3")
                .containsEntry("sourceSystem", "cms-v2");
        assertThat(parsed.fields().get(0).key()).isEqualTo("title");
        assertThat(parsed.fields().get(0).minLength()).isEqualTo(3);
        assertThat(parsed.fields().get(0).legacy())
                .containsEntry("importedAs", "title")
                .containsEntry("originalType", "string");
        assertThat(parsed.fields().get(17).cardinality()).isEqualTo("one");
        assertThat(parsed.fields().get(17).target()).isEqualTo("authors");
        assertThat(parsed.fields().get(21).component()).isEqualTo("seo");
        assertThat(parsed.fields().get(21).publicRead()).isFalse();
        assertThat(parsed.fields().get(22).components()).containsExactly("hero", "cta");

        JsonNode reserialised = objectMapper.valueToTree(parsed);
        assertSameJson("reserialised.fields", actualFields, reserialised.path("fields"));
    }

    private static void assertSameJson(String path, JsonNode expected, JsonNode actual) {
        if (expected.isNumber()) {
            assertThat(actual.isNumber()).as(path + " must be numeric").isTrue();
            assertThat(actual.decimalValue()).as(path).isEqualByComparingTo(expected.decimalValue());
        } else if (expected.isArray()) {
            assertThat(actual.isArray()).as(path + " must be an array").isTrue();
            assertThat(actual).as(path).hasSameSizeAs(expected);
            for (int index = 0; index < expected.size(); index++) {
                assertSameJson(path + "[" + index + "]", expected.get(index), actual.get(index));
            }
        } else if (expected.isObject()) {
            assertThat(actual.isObject()).as(path + " must be an object").isTrue();
            Iterator<String> names = expected.fieldNames();
            while (names.hasNext()) {
                String property = names.next();
                assertThat(actual.has(property)).as(path + "." + property + " is missing").isTrue();
                assertSameJson(path + "." + property, expected.get(property), actual.get(property));
            }
        } else {
            assertThat(actual).as(path).isEqualTo(expected);
        }
    }
}
