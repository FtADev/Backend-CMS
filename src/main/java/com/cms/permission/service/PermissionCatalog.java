package com.cms.permission.service;

import java.util.List;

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

    private PermissionCatalog() {
    }
}
