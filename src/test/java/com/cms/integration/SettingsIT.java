package com.cms.integration;

import com.cms.support.AbstractPhase8IT;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SettingsIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/settings";

    @Test
    void readsAndReplacesTheDocument() throws Exception {
        Session session = superAdmin();
        mockMvc.perform(as(get(BASE), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workspaceName").exists())
                .andExpect(jsonPath("$.data.cmsName").exists())
                .andExpect(jsonPath("$.data.timezone").exists())
                .andExpect(jsonPath("$.data.defaultLocale").exists())
                .andExpect(jsonPath("$.data.fallbackLocale").exists())
                .andExpect(jsonPath("$.data.maxUploadMb").isNumber())
                .andExpect(jsonPath("$.data.pageSize").isNumber())
                .andExpect(jsonPath("$.data.maxPageSize").isNumber());

        mockMvc.perform(as(put(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(valid())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workspaceName").value("Acme"))
                .andExpect(jsonPath("$.data.timezone").value("Europe/Berlin"))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.maxPageSize").value(80))
                .andExpect(jsonPath("$.data.maxUploadMb").value(20));

        mockMvc.perform(as(get(BASE), session))
                .andExpect(jsonPath("$.data.workspaceName").value("Acme"))
                .andExpect(jsonPath("$.data.previewUrlTemplate")
                        .value("https://preview.example.test/{locale}/{slug}"));
    }

    @Test
    void rejectsEveryInvalidBound() throws Exception {
        Session session = superAdmin();

        assertRejected(session, with("pageSize", 0), "OUT_OF_RANGE");
        assertRejected(session, with("maxPageSize", 101), "OUT_OF_RANGE");
        assertRejected(session, with("pageSize", 90), "PAGE_SIZE_EXCEEDS_MAX");
        assertRejected(session, with("maxUploadMb", 9999), "OUT_OF_RANGE");
        assertRejected(session, with("timezone", "Mars/Olympus"), "INVALID_TIMEZONE");
        assertRejected(session, with("adminEmail", "not-an-email"), "INVALID_EMAIL");
        assertRejected(session, with("defaultLocale", "zz"), "UNKNOWN_LOCALE");
        assertRejected(session, with("previewUrlTemplate", "javascript:alert(1)"), "UNSAFE_SCHEME");
        assertRejected(session, with("previewUrlTemplate", "https://preview.test/{unknown}"),
                "UNKNOWN_PLACEHOLDER");
    }

    @Test
    void rejectsAStaleVersion() throws Exception {
        Session session = superAdmin();
        long version = currentVersion(session);
        Map<String, Object> body = valid();
        body.put("version", version);

        mockMvc.perform(as(put(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        body.put("workspaceName", "Second write");
        mockMvc.perform(as(put(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    void publicEndpointExposesOnlyTheSafeSubset() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/public/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workspaceName").exists())
                .andExpect(jsonPath("$.data.cmsName").exists())
                .andExpect(jsonPath("$.data.defaultLocale").exists())
                .andExpect(jsonPath("$.data.fallbackLocale").exists())
                .andExpect(jsonPath("$.data.timezone").exists())
                .andExpect(jsonPath("$.data.adminEmail").doesNotExist())
                .andExpect(jsonPath("$.data.previewUrlTemplate").doesNotExist())
                .andExpect(jsonPath("$.data.maxUploadMb").doesNotExist())
                .andExpect(jsonPath("$.data.pageSize").doesNotExist())
                .andExpect(jsonPath("$.data.version").doesNotExist())
                .andReturn();
        String etag = result.getResponse().getHeader("ETag");
        assertThat(etag).isNotBlank();
        mockMvc.perform(get("/api/v1/public/settings").header("If-None-Match", etag))
                .andExpect(status().isNotModified());
    }

    @Test
    void enforcesPermissions() throws Exception {
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        Session author = sessionFor("author");
        mockMvc.perform(as(get(BASE), author)).andExpect(status().isForbidden());
        mockMvc.perform(as(put(BASE), author).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(valid())))
                .andExpect(status().isForbidden());
    }

    private void assertRejected(Session session, Map<String, Object> body, String code)
            throws Exception {
        mockMvc.perform(as(put(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value(code));
    }

    private long currentVersion(Session session) throws Exception {
        MvcResult result = mockMvc.perform(as(get(BASE), session))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .at("/data/version").asLong();
    }

    private static Map<String, Object> valid() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceName", "Acme");
        body.put("cmsName", "Acme CMS");
        body.put("timezone", "Europe/Berlin");
        body.put("adminEmail", "admin@acme.test");
        body.put("defaultLocale", "en");
        body.put("fallbackLocale", "en");
        body.put("maxUploadMb", 20);
        body.put("pageSize", 20);
        body.put("maxPageSize", 80);
        body.put("previewUrlTemplate", "https://preview.example.test/{locale}/{slug}");
        return body;
    }

    private static Map<String, Object> with(String key, Object value) {
        Map<String, Object> body = valid();
        body.put(key, value);
        return body;
    }
}
