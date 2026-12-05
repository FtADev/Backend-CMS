package com.cms.role.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** Full replacement of a role's display fields and permission grants; the code is immutable. */
public record UpdateRoleRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 500) String description,
        @NotNull Map<String, List<String>> permissions) {
}
