package com.cms.contenttype.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** Replace a content type's metadata and full field list. Field keys are immutable. */
public record UpdateContentTypeRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 64) String apiId,
        @Size(max = 40) String icon,
        @Size(max = 5000) String description,
        @Size(max = 64) String titleField,
        Map<String, String> legacy,
        @NotNull @Valid List<FieldRequest> fields) {
}
