package com.cms.permission.service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The static permission catalog. It mirrors V1's seed data and the frontend's
 * {@code PERMISSION_MODULES}; the matrix endpoint renders from this list, while
 * enforcement always uses database grants.
 */
public final class PermissionCatalog {

    public record ModuleDefinition(String id, String label) {
    }

    public record ActionDefinition(String id, String label) {
    }

    public static final List<ModuleDefinition> MODULES = List.of(
            new ModuleDefinition("content", "Content"),
            new ModuleDefinition("content-types", "Content Types"),
            new ModuleDefinition("components", "Components"),
            new ModuleDefinition("media", "Media"),
            new ModuleDefinition("pages", "Pages"),
            new ModuleDefinition("publishing", "Publishing"),
            new ModuleDefinition("users", "Users"),
            new ModuleDefinition("roles", "Roles"),
            new ModuleDefinition("menus", "Menus"),
            new ModuleDefinition("api-management", "API Management"),
            new ModuleDefinition("webhooks", "Webhooks"),
            new ModuleDefinition("settings", "Settings"),
            new ModuleDefinition("activity-logs", "Activity Logs"));

    public static final List<ActionDefinition> ACTIONS = List.of(
            new ActionDefinition("read", "Read"),
            new ActionDefinition("create", "Create"),
            new ActionDefinition("update", "Update"),
            new ActionDefinition("delete", "Delete"),
            new ActionDefinition("publish", "Publish"),
            new ActionDefinition("approve", "Approve"),
            new ActionDefinition("manage", "Manage"));

    public static final Set<String> MODULE_IDS = MODULES.stream()
            .map(ModuleDefinition::id)
            .collect(Collectors.toUnmodifiableSet());

    public static final Set<String> ACTION_IDS = ACTIONS.stream()
            .map(ActionDefinition::id)
            .collect(Collectors.toUnmodifiableSet());

    private static final Map<String, String> MODULE_LABELS = MODULES.stream()
            .collect(Collectors.toUnmodifiableMap(ModuleDefinition::id, ModuleDefinition::label));

    private static final Map<String, String> ACTION_LABELS = ACTIONS.stream()
            .collect(Collectors.toUnmodifiableMap(ActionDefinition::id, ActionDefinition::label));

    public static String moduleLabel(String id) {
        return MODULE_LABELS.getOrDefault(id, id);
    }

    public static String actionLabel(String id) {
        return ACTION_LABELS.getOrDefault(id, id);
    }

    private PermissionCatalog() {
    }
}
