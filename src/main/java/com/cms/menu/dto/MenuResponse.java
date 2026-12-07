package com.cms.menu.dto;

import java.time.Instant;
import java.util.List;

/** The frontend {@code MenuDefinition}. */
public record MenuResponse(
        String id,
        String uid,
        String name,
        String description,
        String locale,
        List<MenuItemPayload> items,
        Instant updatedAt,
        long version) {
}
