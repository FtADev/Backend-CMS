package com.cms.role.service;

import com.cms.common.exception.NotFoundException;
import com.cms.role.domain.Role;
import com.cms.role.repository.RoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read-only role access for other modules. Role writes live in {@link RoleService}. */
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
    public List<Role> findAll() {
        return roleRepository.findAllByOrderBySystemDescNameAsc();
    }

    @Transactional(readOnly = true)
    public Map<UUID, Role> findAllByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return roleRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Role::getId, Function.identity()));
    }

    @Transactional(readOnly = true)
    public Role requireByCode(String code) {
        return roleRepository.findByCode(code)
                .orElseThrow(() -> NotFoundException.of("Role", code));
    }

    @Transactional(readOnly = true)
    public UUID requireIdByCode(String code) {
        return requireByCode(code).getId();
    }
}
