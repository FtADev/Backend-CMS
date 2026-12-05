package com.cms.contenttype.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** One field definition as returned by the API; mirrors the frontend `FieldDef`. */
public record FieldResponse(
        String key,
        String name,
        String type,
        boolean required,
        boolean localized,
        String help,
        List<String> options,
        String target,
        String cardinality,
        BigDecimal min,
        BigDecimal max,
        Integer minLength,
        Integer maxLength,
        Integer precision,
        boolean multiple,
        String component,
        List<String> components,
        List<String> mediaTypes,
        boolean publicRead,
        Map<String, String> legacy) {
}
