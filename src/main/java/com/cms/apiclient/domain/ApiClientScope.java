package com.cms.apiclient.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The complete scope catalog. Scopes gate public delivery routes only; they never grant
 * an admin permission and {@code content:preview} is reserved for a future
 * admin-authenticated preview endpoint, so it unlocks nothing in v1.
 */
public enum ApiClientScope {

    CONTENT_READ("content:read", "Read published content types and documents"),
    CONTENT_PREVIEW("content:preview", "Reserved for the future authenticated preview endpoint"),
    MEDIA_READ("media:read", "Read public media metadata"),
    MENUS_READ("menus:read", "Read published menus"),
    SETTINGS_READ("settings:read", "Read the public settings subset");

    private final String value;
    private final String description;

    ApiClientScope(String value, String description) {
        this.value = value;
        this.description = description;
    }

    public String value() {
        return value;
    }

    public String description() {
        return description;
    }

    public static Optional<ApiClientScope> fromValue(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String candidate = raw.trim();
        for (ApiClientScope scope : values()) {
            if (scope.value.equals(candidate)) {
                return Optional.of(scope);
            }
        }
        return Optional.empty();
    }

    public static Set<String> valuesSet() {
        return Set.of(CONTENT_READ.value, CONTENT_PREVIEW.value, MEDIA_READ.value,
                MENUS_READ.value, SETTINGS_READ.value);
    }

    public static List<Map<String, String>> catalog() {
        return java.util.Arrays.stream(values())
                .map(scope -> {
                    Map<String, String> entry = new LinkedHashMap<>();
                    entry.put("value", scope.value);
                    entry.put("description", scope.description);
                    return Map.copyOf(entry);
                })
                .toList();
    }
}
