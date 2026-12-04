package com.cms.role.service;

import com.cms.common.exception.NotFoundException;
import com.cms.role.domain.Role;
import com.cms.role.repository.RoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** Read-only role access for other modules; role CRUD arrives in Phase 3. */
@Service
public class RoleQueryService {

    private final RoleRepository roleRepository;

    public RoleQueryService(RoleRepository roleRepository) {
        this.roleRepository = roleRepository;
    }

    @Transactional(readOnly = true)
    public Optional<Role> findByCode(String code) {
        return roleRepository.findByCode(code);
    }

    @Transactional(readOnly = true)
    public Optional<Role> findById(UUID id) {
        return roleRepository.findById(id);
    }

    @Transactional(readOnly = true)
    public UUID requireIdByCode(String code) {
        return roleRepository.findByCode(code)
                .map(Role::getId)
                .orElseThrow(() -> NotFoundException.of("Role", code));
    }
}
