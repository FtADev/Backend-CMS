package com.cms.permission.service;

import com.cms.permission.repository.PermissionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/** Read-only permission grants. Grants are never modified here. */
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
}
