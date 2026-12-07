package com.cms.menu.dto;

import java.util.List;

/** {@code uid} is optional; when omitted it is derived from the name and must stay unique. */
public record CreateMenuRequest(
        String uid,
        String name,
        String description,
        String locale,
        List<MenuItemPayload> items) {
}
