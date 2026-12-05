package com.cms.contenttype.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** Create a content type or single type. Components use the component endpoint. */
public record CreateContentTypeRequest(
        @NotBlank @Size(max = 64) String uid,
        @NotBlank @Size(max = 64) String apiId,
        @NotBlank @Size(max = 160) String name,
        @Size(max = 64) String kind,
        @Size(max = 40) String icon,
        @Size(max = 5000) String description,
        @Size(max = 64) String titleField,
        Map<String, String> legacy,
        @Valid List<FieldRequest> fields) {
}
