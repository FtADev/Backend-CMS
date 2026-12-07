package com.cms.integration;

import com.cms.support.AbstractEntryIT;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LocaleIT extends AbstractEntryIT {

    private final List<String> createdLocales = new ArrayList<>();

    @AfterEach
    void removeLocaleFixtures() {
        for (String code : createdLocales) {
            jdbcTemplate.update("delete from entries where locale = ?", code);
            jdbcTemplate.update("delete from locales where code = ?", code);
        }
        createdLocales.clear();
    }

    private void createLocale(Session admin, String code, String label, String direction,
                              String fallback, Boolean enabled) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("code", code);
        body.put("label", label);
        body.put("direction", direction);
        body.put("fallback", fallback);
        body.put("enabled", enabled);
        mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), admin, body))
                .andExpect(status().isCreated());
        createdLocales.add(code);
    }

    private String createType(Session admin) throws Exception {
        String uid = "locale-articles-" + suffix();
        createContentType(admin, titled(schema(uid, "Locale articles", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("slug", "Slug", "UID", Map.of("required", true)))), "title"));
        return uid;
    }

    @Test
    void managesLocalesAndRejectsInvalidCodesAndFallbackCycles() throws Exception {
        Session admin = superAdmin();

        mockMvc.perform(authed(get("/api/v1/admin/locales"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].code", org.hamcrest.Matchers.hasItems("en", "fa-IR")));

        createLocale(admin, "de-DE", "German", "ltr", "en", true);
        mockMvc.perform(authed(get("/api/v1/admin/locales"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'de-DE')].label")
                        .value(org.hamcrest.Matchers.hasItem("German")));

        mockMvc.perform(authedWrite(patch("/api/v1/admin/locales/de-DE"), admin,
                        Map.of("label", "Deutsch", "direction", "rtl")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.label").value("Deutsch"))
                .andExpect(jsonPath("$.data.direction").value("rtl"))
                .andExpect(jsonPath("$.data.fallback").value("en"));

        mockMvc.perform(authedWrite(patch("/api/v1/admin/locales/de-DE"), admin,
                        Map.of("fallback", "de-DE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("SELF_FALLBACK"));

        createLocale(admin, "aa-AA", "Alpha", "ltr", "de-DE", true);
        createLocale(admin, "bb-BB", "Beta", "ltr", "aa-AA", true);
        mockMvc.perform(authedWrite(patch("/api/v1/admin/locales/aa-AA"), admin,
                        Map.of("fallback", "bb-BB")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("FALLBACK_CYCLE"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), admin,
                        Map.of("code", "not a code!", "label", "Bad", "direction", "ltr")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), admin,
                        Map.of("code", "cc-CC", "label", "Bad direction", "direction", "up")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/bb-BB"), admin))
                .andExpect(status().isNoContent());
        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/aa-AA"), admin))
                .andExpect(status().isNoContent());
        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/de-DE"), admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void deletionIsGuardedAndDisabledLocalesCannotReceiveNewEntries() throws Exception {
        Session admin = superAdmin();
        String type = createType(admin);
        createLocale(admin, "zz-ZZ", "Zeta", "ltr", "en", true);

        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/en"), admin))
                .andExpect(status().isConflict());

        createEntry(admin, type, "zz-ZZ", Map.of("title", "Zeta entry", "slug", "zeta-" + suffix()));
        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/zz-ZZ"), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        mockMvc.perform(authedWrite(patch("/api/v1/admin/locales/zz-ZZ"), admin,
                        Map.of("enabled", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(type, "zz-ZZ", Map.of("title", "Blocked", "slug", "blocked-" + suffix()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("LOCALE_DISABLED"));

        mockMvc.perform(get("/api/v1/public/locales"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].code", org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem("zz-ZZ"))));

        // Existing entry data is untouched by disabling; deleting it is required first.
        jdbcTemplate.update("delete from entries where locale = 'zz-ZZ'");
        mockMvc.perform(authedWrite(delete("/api/v1/admin/locales/zz-ZZ"), admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void localeEndpointsRequireAuthenticationAndTheDocumentedPermissions() throws Exception {
        mockMvc.perform(get("/api/v1/admin/locales")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/locales").header(org.springframework.http.HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/admin/locales/en").header(org.springframework.http.HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/admin/locales/en").header(org.springframework.http.HttpHeaders.ORIGIN, ORIGIN)).andExpect(status().isForbidden());

        Session admin = superAdmin();
        Session contentOnly = loginWithPermissions(admin, Map.of("content", List.of("read")));
        mockMvc.perform(authed(get("/api/v1/admin/locales"), contentOnly))
                .andExpect(status().isForbidden());
        mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), contentOnly,
                        Map.of("code", "dd-DD", "label", "Denied", "direction", "ltr")))
                .andExpect(status().isForbidden());

        Session settings = loginWithPermissions(admin, Map.of(
                "settings", List.of("read", "update")));
        mockMvc.perform(authed(get("/api/v1/admin/locales"), settings)).andExpect(status().isOk());
        MvcResult created = mockMvc.perform(authedWrite(post("/api/v1/admin/locales"), settings,
                        Map.of("code", "dd-DD", "label", "Allowed", "direction", "ltr")))
                .andExpect(status().isCreated()).andReturn();
        createdLocales.add("dd-DD");
        JsonNode body = body(created);
        assertThat(body.path("data").has("fallback")).isFalse();
    }
}
