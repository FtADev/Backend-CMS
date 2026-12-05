package com.cms.user.api;

import com.cms.common.response.ApiResponse;
import com.cms.common.response.PageResponse;
import com.cms.common.web.Pagination;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.user.dto.AdminUserResponse;
import com.cms.user.dto.CreateUserRequest;
import com.cms.user.dto.IssuedTokenResponse;
import com.cms.user.dto.UpdateUserRequest;
import com.cms.user.dto.UserResponse;
import com.cms.user.service.UserAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.Map;
import java.util.UUID;

/** User administration. Every handler carries its explicit permission gate. */
@RestController
@RequestMapping("/api/v1/admin/users")
@Validated
@Tag(name = "Users", description = "User CRUD, activation and session revocation")
public class UserAdminController {

    private static final Map<String, String> SORTABLE = Map.of(
            "name", "name",
            "email", "email",
            "active", "active",
            "createdAt", "createdAt",
            "updatedAt", "updatedAt",
            "lastLoginAt", "lastLoginAt");

    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('users:read')")
    @Operation(summary = "List users with search, role and status filters")
    public PageResponse<UserResponse> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String roleId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
            @RequestParam(required = false) String sort) {
        Pageable pageable = Pagination.pageable(page, size, sort, SORTABLE);
        return userAdminService.search(search, roleId, active, pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('users:read')")
    @Operation(summary = "Get one user")
    public ApiResponse<UserResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(userAdminService.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('users:create')")
    @Operation(summary = "Create a user, optionally with an activation token")
    public ResponseEntity<ApiResponse<AdminUserResponse>> create(
            @Valid @RequestBody CreateUserRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        AdminUserResponse created = userAdminService.create(request, caller);
        return ResponseEntity
                .created(ServletUriComponentsBuilder.fromCurrentRequest()
                        .path("/{id}")
                        .buildAndExpand(created.id())
                        .toUri())
                .body(ApiResponse.of(created));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('users:update')")
    @Operation(summary = "Update a user's profile, role or active status")
    public ApiResponse<UserResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal CurrentUser caller) {
        return ApiResponse.of(userAdminService.update(id, request, caller));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('users:delete')")
    @Operation(summary = "Soft-delete a user (deactivate and end every session)")
    public ResponseEntity<Void> delete(@PathVariable UUID id,
                                       @AuthenticationPrincipal CurrentUser caller) {
        userAdminService.delete(id, caller);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @PostMapping("/{id}/revoke-sessions")
    @PreAuthorize("hasAuthority('users:manage')")
    @Operation(summary = "Revoke every refresh-token family of a user")
    public ResponseEntity<Void> revokeSessions(@PathVariable UUID id) {
        userAdminService.revokeSessions(id);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("hasAuthority('users:manage')")
    @Operation(summary = "Issue a single-use password reset token for a user")
    public ApiResponse<IssuedTokenResponse> resetPassword(@PathVariable UUID id) {
        return ApiResponse.of(userAdminService.resetPassword(id));
    }
}
