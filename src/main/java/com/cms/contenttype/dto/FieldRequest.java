package com.cms.contenttype.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * One field definition as accepted by the API. Mirrors the frontend `FieldDef`; every
 * optional property is null when the client did not send it.
 */
public record FieldRequest(
        @NotBlank @Size(max = 64) String key,
        @NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 32) String type,
        Boolean required,
        Boolean localized,
        @Size(max = 2000) String help,
        List<@NotBlank @Size(max = 200) String> options,
        @Size(max = 64) String target,
        @Size(max = 8) String cardinality,
        BigDecimal min,
        BigDecimal max,
        Integer minLength,
        Integer maxLength,
        Integer precision,
        Boolean multiple,
        @Size(max = 64) String component,
        List<@NotBlank @Size(max = 64) String> components,
        List<@NotBlank @Size(max = 16) String> mediaTypes,
        Boolean publicRead,
        Map<String, String> legacy) {
}
