package com.cms.menu.dto;

import java.util.List;

/**
 * Full menu update. A present field replaces that field; {@code items} replaces the whole
 * tree. Absent fields are unchanged, so a metadata-only save never drops the tree.
 */
public record UpdateMenuRequest(
        String name,
        String description,
        String locale,
        List<MenuItemPayload> items,
        Long version) {
}
