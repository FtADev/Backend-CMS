package com.cms.permission.api;

import com.cms.common.response.ApiResponse;
import com.cms.permission.dto.PermissionCatalogResponse;
import com.cms.permission.service.PermissionQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only permission catalog used by the role editor. */
@RestController
@RequestMapping("/api/v1/admin/permissions")
@Tag(name = "Permissions", description = "Assignable permission catalog")
public class PermissionController {

    private final PermissionQueryService permissions;

    public PermissionController(PermissionQueryService permissions) {
        this.permissions = permissions;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('roles:read')")
    @Operation(summary = "List the permission catalog (modules x actions)")
    public ApiResponse<PermissionCatalogResponse> catalog() {
        return ApiResponse.of(permissions.catalog());
    }
}
