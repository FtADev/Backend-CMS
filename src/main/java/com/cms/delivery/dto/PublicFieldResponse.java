package com.cms.delivery.dto;

import java.math.BigDecimal;
import java.util.List;

public record PublicFieldResponse(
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
        List<String> mediaTypes) {
}
