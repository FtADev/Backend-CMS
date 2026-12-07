package com.cms.menu.dto;

import java.util.List;

/**
 * The frontend {@code MenuItem}: a label, a link and nested children. {@code entryId} is
 * an optional additive field used to bind an item to a published entry; the public
 * projection removes items whose entry is not published.
 *
 * @param id     client-supplied identifier; a UUID is honored, anything else is replaced
 * @param label  visible label
 * @param href   link target (relative path, anchor or http(s) URL)
 * @param entryId optional entry reference
 * @param children nested children, at most four levels below the root
 */
public record MenuItemPayload(
        String id,
        String label,
        String href,
        String entryId,
        List<MenuItemPayload> children) {
}
