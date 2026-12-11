package com.cms.integration;

import com.cms.support.AbstractEntryIT;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves that the 413 comes from the bound {@code cms.entries.max-data-bytes} value, not a
 * hard-coded constant: this context deliberately lowers the limit to 1KB.
 */
@TestPropertySource(properties = "cms.entries.max-data-bytes=1KB")
class EntrySizeLimitIT extends AbstractEntryIT {

    @Test
    void rejectsWritesAboveTheConfiguredLimit() throws Exception {
        Session admin = superAdmin();
        String uid = "size-limit-" + suffix();
        createContentType(admin, titled(schema(uid, "Size limit", "Collection Type", List.of(
                field("title", "Title", "Text", Map.of("required", true)),
                field("body", "Body", "Rich Text"))), "title"));

        mockMvc.perform(authedWrite(post("/api/v1/admin/entries"), admin,
                        entryPayload(uid, "en", Map.of(
                                "title", "Too large",
                                "body", "x".repeat(4_000)))))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("ENTRY_TOO_LARGE"))
                .andExpect(jsonPath("$.error.message", containsString("1024 bytes")));

        // The same document shape is accepted below the configured limit.
        createEntry(admin, uid, Map.of("title", "Small enough", "body", "tiny"));
    }
}
