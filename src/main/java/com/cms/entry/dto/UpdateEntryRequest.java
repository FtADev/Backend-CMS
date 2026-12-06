package com.cms.entry.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Full replacement of the editable document. `version` is mandatory: clients must send
 * the version they read, so a stale write becomes 409 CONCURRENT_MODIFICATION instead of
 * silently overwriting newer content.
 */
public record UpdateEntryRequest(
        @NotNull Long version,
        @NotNull JsonNode data,
        @Size(max = 300) String title,
        @Size(max = 20) String status,
        @Size(max = 200) String note) {
}
