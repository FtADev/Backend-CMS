package com.cms.permission.service;

import com.cms.permission.dto.PermissionCatalogResponse;
import com.cms.permission.repository.PermissionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Read-only permission catalog and grants. Grants are never modified here. */
@Service
public class PermissionQueryService {

    private final PermissionRepository permissionRepository;

    public PermissionQueryService(PermissionRepository permissionRepository) {
        this.permissionRepository = permissionRepository;
    }

    @Transactional(readOnly = true)
    public Set<String> permissionKeysForRole(UUID roleId) {
        return Set.copyOf(permissionRepository.findPermissionKeysByRoleId(roleId));
    }

    /**
     * The catalog the dashboard renders when editing a role. Membership is read from the
     * seeded {@code permissions} table; labels and ordering come from the static catalog
     * so the matrix matches the frontend.
     */
    @Transactional(readOnly = true)
    public PermissionCatalogResponse catalog() {
        Set<String> stored = permissionRepository.findAll().stream()
                .map(permission -> permission.getModule() + ":" + permission.getAction())
                .collect(Collectors.toSet());

        List<PermissionCatalogResponse.ModuleEntry> modules = PermissionCatalog.MODULES.stream()
                .map(module -> new PermissionCatalogResponse.ModuleEntry(
                        module.id(),
                        module.label(),
                        PermissionCatalog.ACTIONS.stream()
                                .filter(action -> stored.contains(module.id() + ":" + action.id()))
                                .map(action -> new PermissionCatalogResponse.ActionEntry(
                                        action.id(), action.label(), module.id() + ":" + action.id()))
                                .toList()))
                .filter(module -> !module.actions().isEmpty())
                .toList();
        return new PermissionCatalogResponse(modules);
    }
}
