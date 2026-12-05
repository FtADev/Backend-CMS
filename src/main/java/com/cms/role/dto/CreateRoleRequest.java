package com.cms.role.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * {@code code} is optional: when omitted it is derived from the name, matching the
 * frontend's slug-style role ids. {@code permissions} maps module to allowed actions.
 */
public record CreateRoleRequest(
        @Size(max = 64) String code,
        @NotBlank @Size(max = 120) String name,
        @Size(max = 500) String description,
        @NotNull Map<String, List<String>> permissions) {
}
