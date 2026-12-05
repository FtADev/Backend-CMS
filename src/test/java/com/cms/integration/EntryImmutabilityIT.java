package com.cms.integration;

import com.cms.contenttype.service.EntryUsagePort;
import com.cms.support.AbstractSchemaIT;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 4 proves the structural guard through its {@link EntryUsagePort}: Phase 5 swaps
 * the no-entries adapter for a real query, the guard itself stays unchanged.
 */
class EntryImmutabilityIT extends AbstractSchemaIT {

    @MockitoBean
    private EntryUsagePort entryUsage;

    @Test
    void blocksTypeChangesAndFieldRemovalOnceEntriesExist() throws Exception {
        Session admin = superAdmin();
        String uid = "with-entries-" + suffix();
        createContentType(admin, schema(uid, "With entries", "Collection Type",
                List.of(field("title", "Title", "Text"), field("body", "Body", "Text"))));

        when(entryUsage.hasEntries(any(UUID.class))).thenReturn(true);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "With entries",
                        "fields", List.of(field("title", "Title", "Number"),
                                field("body", "Body", "Text")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("FIELD_TYPE_IMMUTABLE"));

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "With entries",
                        "fields", List.of(field("title", "Title", "Text")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("FIELD_REMOVAL_FORBIDDEN"));

        mockMvc.perform(authedWrite(delete("/api/v1/admin/content-types/" + uid), admin))
                .andExpect(status().isConflict());
    }

    @Test
    void allowsAddingFieldsWhileEntriesExist() throws Exception {
        Session admin = superAdmin();
        String uid = "additive-" + suffix();
        createContentType(admin, schema(uid, "Additive", "Collection Type",
                List.of(field("title", "Title", "Text"))));

        when(entryUsage.hasEntries(any(UUID.class))).thenReturn(true);

        mockMvc.perform(authedWrite(put("/api/v1/admin/content-types/" + uid), admin, Map.of(
                        "name", "Additive",
                        "fields", List.of(field("title", "Title", "Text"),
                                field("summary", "Summary", "Textarea")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.fields", org.hamcrest.Matchers.hasSize(2)));
    }
}
