package com.cms.support;

import org.springframework.test.web.servlet.MvcResult;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared entry fixtures. Entries are removed with their tracked content types. */
public abstract class AbstractEntryIT extends AbstractSchemaIT {

    protected Map<String, Object> entryPayload(String type, String locale, Object data) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("type", type);
        request.put("locale", locale);
        request.put("data", data);
        return request;
    }

    protected MvcResult createEntryRequest(Session admin, Map<String, Object> request) throws Exception {
        return mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin, request))
                .andReturn();
    }

    protected UUID createEntry(Session admin, String type, String locale, Object data) throws Exception {
        MvcResult result = createEntryRequest(admin, entryPayload(type, locale, data));
        if (result.getResponse().getStatus() != 201) {
            throw new IllegalStateException("Entry creation failed with status "
                    + result.getResponse().getStatus() + ": " + result.getResponse().getContentAsString());
        }
        return UUID.fromString(body(result).path("data").path("id").asText());
    }

    protected UUID createEntry(Session admin, String type, Object data) throws Exception {
        return createEntry(admin, type, "en", data);
    }

    protected UUID createEntryExpecting(Session admin, String type, Object data, int status)
            throws Exception {
        MvcResult result = createEntryRequest(admin, entryPayload(type, "en", data));
        org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(status);
        return result.getResponse().getStatus() == 201
                ? UUID.fromString(body(result).path("data").path("id").asText()) : null;
    }

    protected Map<String, Object> updatePayload(long version, Object data) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("version", version);
        request.put("data", data);
        return request;
    }
}
