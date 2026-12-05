package com.cms.permission.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.permission.domain.Permission;
import com.cms.permission.repository.PermissionRepository;
import com.cms.permission.repository.RoleGrantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Validation and persistence of role permission grants. A request is expressed as
 * {@code {module: [action, …]}}; only catalog pairs are accepted, so an unknown module
 * or action is a request error rather than a silent no-op.
 */
@Service
public class PermissionGrantService {

    private final PermissionRepository permissionRepository;
    private final RoleGrantRepository roleGrants;

    public PermissionGrantService(PermissionRepository permissionRepository,
                                  RoleGrantRepository roleGrants) {
        this.permissionRepository = permissionRepository;
        this.roleGrants = roleGrants;
    }

    /** Normalizes and validates a requested matrix into {@code module:action} keys. */
    public Set<String> validatedKeys(Map<String, List<String>> requested) {
        if (requested == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Request validation failed.",
                    List.of(new FieldError("permissions", "REQUIRED", "Permissions are required.")));
        }
        List<FieldError> errors = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();

        requested.forEach((rawModule, rawActions) -> {
            String module = rawModule == null ? "" : rawModule.trim();
            String path = "permissions." + module;
            if (!PermissionCatalog.MODULE_IDS.contains(module)) {
                errors.add(new FieldError(path, "UNKNOWN_MODULE", "Unknown permission module."));
                return;
            }
            if (rawActions == null) {
                errors.add(new FieldError(path, "REQUIRED", "Actions are required for this module."));
                return;
            }
            for (String rawAction : rawActions) {
                String action = rawAction == null ? "" : rawAction.trim();
                if (!PermissionCatalog.ACTION_IDS.contains(action)) {
                    errors.add(new FieldError(path, "UNKNOWN_ACTION",
                            "Unknown permission action '" + action + "'."));
                    continue;
                }
                keys.add(module + ":" + action);
            }
        });

        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Request validation failed.", errors);
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(keys));
    }

    @Transactional
    public void replace(UUID roleId, Collection<String> keys) {
        Map<String, UUID> ids = permissionRepository.findAll().stream()
                .collect(Collectors.toMap(
                        permission -> permission.getModule() + ":" + permission.getAction(),
                        Permission::getId,
                        (left, right) -> left));
        List<UUID> permissionIds = keys.stream()
                .sorted()
                .map(ids::get)
                .filter(Objects::nonNull)
                .toList();
        if (permissionIds.size() != keys.size()) {
            throw new IllegalStateException("Permission catalog is out of sync with the database seed.");
        }
        roleGrants.replace(roleId, permissionIds);
    }

    @Transactional(readOnly = true)
    public Set<String> keysForRole(UUID roleId) {
        return roleGrants.keysForRole(roleId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, Set<String>> keysForRoles(Collection<UUID> roleIds) {
        return roleGrants.keysForRoles(roleIds);
    }

    /** Groups keys by module for API responses; only granted modules appear. */
    public static Map<String, List<String>> grouped(Collection<String> keys) {
        Map<String, TreeSet<String>> byModule = new TreeMap<>();
        for (String key : keys) {
            String[] parts = key.split(":", 2);
            if (parts.length == 2) {
                byModule.computeIfAbsent(parts[0], ignored -> new TreeSet<>()).add(parts[1]);
            }
        }
        Map<String, List<String>> result = new java.util.LinkedHashMap<>();
        byModule.forEach((module, actions) -> result.put(module, List.copyOf(actions)));
        return result;
    }
}
