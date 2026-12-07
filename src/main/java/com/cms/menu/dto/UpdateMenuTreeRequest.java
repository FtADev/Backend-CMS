package com.cms.menu.dto;

import java.util.List;

/** Tree-only update: menu metadata is never touched by this endpoint. */
public record UpdateMenuTreeRequest(
        List<MenuItemPayload> items,
        Long version) {
}
