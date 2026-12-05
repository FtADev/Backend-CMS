package com.cms.role.dto;

import java.util.List;
import java.util.Map;

/**
 * Role representation. {@code id} is the role code (the same value the frontend stores in
 * {@code WorkspaceUser.roleId}); permissions are the stored grants grouped by module.
 */
public record RoleResponse(
        String id,
        String name,
        String description,
        Map<String, List<String>> permissions,
        boolean system,
        long userCount) {
}
