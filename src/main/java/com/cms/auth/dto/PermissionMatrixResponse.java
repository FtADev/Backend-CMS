package com.cms.auth.dto;

import java.util.List;

/**
 * The module × action matrix the dashboard renders. It describes the catalog, not the
 * caller's grants; authorization always uses database grants.
 */
public record PermissionMatrixResponse(List<ModuleEntry> modules) {

    public record ModuleEntry(String id, String label, List<ActionEntry> actions) {
    }

    public record ActionEntry(String id, String label) {
    }
}
