package com.cms.role.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.permission.service.GrantGuard;
import com.cms.permission.service.PermissionGrantService;
import com.cms.role.domain.Role;
import com.cms.role.dto.CreateRoleRequest;
import com.cms.role.dto.RoleResponse;
import com.cms.role.dto.UpdateRoleRequest;
import com.cms.role.repository.RoleRepository;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.user.service.UserAccountService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Role administration. The role code is the public identifier and is immutable once
 * created; permission replacement is atomic, and preset roles cannot be deleted.
 */
@Service
public class RoleService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final String SUPER_ADMIN = "super-admin";
    private static final String ROLES_MANAGE = "roles:manage";

    private final RoleRepository roleRepository;
    private final RoleQueryService roles;
    private final PermissionGrantService permissionGrants;
    private final GrantGuard grantGuard;
    private final UserAccountService userAccounts;
    private final Events events;

    public RoleService(RoleRepository roleRepository,
                       RoleQueryService roles,
                       PermissionGrantService permissionGrants,
                       GrantGuard grantGuard,
                       UserAccountService userAccounts,
                       Events events) {
        this.roleRepository = roleRepository;
        this.roles = roles;
        this.permissionGrants = permissionGrants;
        this.grantGuard = grantGuard;
        this.userAccounts = userAccounts;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<RoleResponse> list() {
        List<Role> all = roles.findAll();
        Map<UUID, Set<String>> grants = permissionGrants.keysForRoles(all.stream().map(Role::getId).toList());
        Map<UUID, Long> counts = userAccounts.userCountsByRole();
        return all.stream()
                .map(role -> toResponse(
                        role,
                        grants.getOrDefault(role.getId(), Set.of()),
                        counts.getOrDefault(role.getId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public RoleResponse get(String code) {
        Role role = roles.requireByCode(code);
        Set<String> grants = permissionGrants.keysForRole(role.getId());
        return toResponse(role, grants, userAccounts.countByRoleId(role.getId()));
    }

    @Transactional
    public RoleResponse create(CreateRoleRequest request, CurrentUser caller) {
        Set<String> keys = permissionGrants.validatedKeys(request.permissions());
        grantGuard.requireGrantable(caller, keys);

        String code = resolveCode(request.code(), request.name());
        if (roleRepository.existsByCode(code)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Role code '" + code + "' is already in use.");
        }

        Role role = new Role(
                UUID.randomUUID(),
                code,
                request.name().trim(),
                descriptionOrNull(request.description()),
                false);
        roleRepository.saveAndFlush(role);
        permissionGrants.replace(role.getId(), keys);
        events.record("role.created", "role", code, "Role created",
                Map.of("permissions", keys.size()));
        return toResponse(role, keys, 0);
    }

    @Transactional
    public RoleResponse update(String code, UpdateRoleRequest request, CurrentUser caller) {
        Role role = roles.requireByCode(code);
        Set<String> keys = permissionGrants.validatedKeys(request.permissions());
        grantGuard.requireGrantable(caller, keys);

        if (SUPER_ADMIN.equals(role.getCode()) && !keys.contains(ROLES_MANAGE)) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "The super-admin role must keep the roles:manage permission.");
        }

        role.rename(request.name().trim(), descriptionOrNull(request.description()));
        roleRepository.saveAndFlush(role);
        permissionGrants.replace(role.getId(), keys);
        events.record("role.updated", "role", code, "Role permissions updated",
                Map.of("permissions", keys.size()));
        return toResponse(role, keys, userAccounts.countByRoleId(role.getId()));
    }

    @Transactional
    public void delete(String code) {
        Role role = roles.requireByCode(code);
        if (role.isSystem()) {
            throw new ApiException(ErrorCode.CONFLICT, "System roles cannot be deleted.");
        }
        if (userAccounts.countByRoleId(role.getId()) > 0) {
            throw new ApiException(ErrorCode.ROLE_IN_USE,
                    "Role '" + code + "' is assigned to users and cannot be deleted.");
        }
        try {
            roleRepository.delete(role);
            roleRepository.flush();
            events.record("role.deleted", "role", code, "Role deleted");
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.ROLE_IN_USE,
                    "Role '" + code + "' is assigned to users and cannot be deleted.");
        }
    }

    private static RoleResponse toResponse(Role role, Collection<String> keys, long userCount) {
        return new RoleResponse(
                role.getCode(),
                role.getName(),
                role.getDescription(),
                PermissionGrantService.grouped(keys),
                role.isSystem(),
                userCount);
    }

    private static String resolveCode(String requested, String name) {
        String candidate = requested == null || requested.isBlank()
                ? slugify(name)
                : requested.trim().toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(candidate).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Request validation failed.",
                    List.of(new FieldError("code", "INVALID_FORMAT",
                            "Role code must be 2-64 lowercase letters, digits or hyphens.")));
        }
        return candidate;
    }

    private static String slugify(String name) {
        String slug = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.length() > 64 ? slug.substring(0, 64).replaceAll("-+$", "") : slug;
    }

    private static String descriptionOrNull(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        return description.trim();
    }
}
