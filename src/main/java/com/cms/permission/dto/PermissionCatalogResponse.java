package com.cms.permission.dto;

import java.util.List;

/**
 * The assignable permission catalog: modules × actions, each action carrying the
 * {@code module:action} key stored in {@code role_permissions}. It describes what can be
 * granted, never what the caller holds.
 */
public record PermissionCatalogResponse(List<ModuleEntry> modules) {

    public record ModuleEntry(String id, String label, List<ActionEntry> actions) {
    }

    public record ActionEntry(String id, String label, String key) {
    }
}
