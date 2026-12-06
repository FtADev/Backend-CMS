package com.cms.contenttype.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Read-only field definition consumed by the entries module. Deliberately contains only
 * validation-relevant data, so entry code never depends on content-type entities.
 */
public record EntryFieldSpec(
        String key,
        String name,
        String type,
        boolean required,
        boolean localized,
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
        List<String> mediaTypes) {
}
