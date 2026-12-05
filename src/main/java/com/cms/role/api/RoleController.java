package com.cms.role.api;

import com.cms.common.response.ApiResponse;
import com.cms.role.dto.CreateRoleRequest;
import com.cms.role.dto.RoleResponse;
import com.cms.role.dto.UpdateRoleRequest;
import com.cms.role.service.RoleService;
import com.cms.security.service.Authorities.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;

/** Role administration. Every handler carries its explicit permission gate. */
@RestController
@RequestMapping("/api/v1/admin/roles")
@Tag(name = "Roles", description = "Role CRUD and permission replacement")
public class RoleController {

    private final RoleService roleService;

    public RoleController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('roles:read')")
    @Operation(summary = "List roles with their grants and user counts")
    public ApiResponse<List<RoleResponse>> list() {
        return ApiResponse.of(roleService.list());
    }

    @GetMapping("/{code}")
    @PreAuthorize("hasAuthority('roles:read')")
    @Operation(summary = "Get one role by code")
    public ApiResponse<RoleResponse> get(@PathVariable String code) {
        return ApiResponse.of(roleService.get(code));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('roles:create')")
    @Operation(summary = "Create a custom role")
    public ResponseEntity<ApiResponse<RoleResponse>> create(
            @Valid @RequestBody CreateRoleRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        RoleResponse created = roleService.create(request, caller);
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{code}")
                        .buildAndExpand(created.id())
                        .toUri())
                .body(ApiResponse.of(created));
    }

    @PutMapping("/{code}")
    @PreAuthorize("hasAuthority('roles:update')")
    @Operation(summary = "Replace a role's name, description and permission grants")
    public ApiResponse<RoleResponse> update(
            @PathVariable String code,
            @Valid @RequestBody UpdateRoleRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(roleService.update(code, request, caller));
    }

    @DeleteMapping("/{code}")
    @PreAuthorize("hasAuthority('roles:delete')")
    @Operation(summary = "Delete an unassigned custom role")
    public ResponseEntity<Void> delete(@PathVariable String code) {
        roleService.delete(code);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}
