package com.cms.entry.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Create request. `data` defaults to an empty object. `translationGroupId` joins an
 * existing translation group; when omitted a new group is created.
 */
public record CreateEntryRequest(
        @NotBlank @Size(max = 64) String type,
        @NotBlank @Size(max = 16) String locale,
        JsonNode data,
        @Size(max = 300) String title,
        @Size(max = 200) String slug,
        UUID translationGroupId,
        @Size(max = 20) String status,
        @Size(max = 200) String note) {
}
