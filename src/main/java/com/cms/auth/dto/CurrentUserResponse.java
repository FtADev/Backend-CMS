package com.cms.auth.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** {@code /auth/me}: identity, role and effective permissions grouped by module. */
public record CurrentUserResponse(
        UUID id,
        String name,
        String email,
        RoleRef role,
        Map<String, List<String>> permissions) {

    public record RoleRef(String id, String name) {
    }
}
