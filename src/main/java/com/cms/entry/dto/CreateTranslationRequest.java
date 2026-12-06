package com.cms.entry.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Adds one locale version to the parent entry's translation group. */
public record CreateTranslationRequest(
        @NotBlank @Size(max = 16) String locale,
        @NotNull JsonNode data,
        @Size(max = 300) String title,
        @Size(max = 200) String slug,
        @Size(max = 20) String status,
        @Size(max = 200) String note) {
}
