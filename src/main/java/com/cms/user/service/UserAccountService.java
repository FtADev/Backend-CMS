package com.cms.user.service;

import com.cms.common.exception.NotFoundException;
import com.cms.role.domain.Role;
import com.cms.role.service.RoleQueryService;
import com.cms.user.domain.User;
import com.cms.user.dto.UserAccount;
import com.cms.user.repository.UserRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Account persistence owned by the {@code user} module. Other modules (auth, security,
 * roles) use this service, never {@link UserRepository} directly.
 */
@Service
public class UserAccountService {

    private final UserRepository userRepository;
    private final RoleQueryService roleQueryService;

    public UserAccountService(UserRepository userRepository, RoleQueryService roleQueryService) {
        this.userRepository = userRepository;
        this.roleQueryService = roleQueryService;
    }

    @Transactional(readOnly = true)
    public Optional<UserAccount> findByEmail(String email) {
        return userRepository.findByEmail(normalizeEmail(email)).map(this::toAccount);
    }

    @Transactional(readOnly = true)
    public Optional<UserAccount> findById(UUID id) {
        return userRepository.findById(id).map(this::toAccount);
    }

    @Transactional(readOnly = true)
    public UserAccount requireById(UUID id) {
        return findById(id).orElseThrow(() -> NotFoundException.of("User", id));
    }

    @Transactional(readOnly = true)
    public boolean existsByEmail(String email) {
        return userRepository.existsByEmail(normalizeEmail(email));
    }

    @Transactional(readOnly = true)
    public long count() {
        return userRepository.count();
    }

    @Transactional(readOnly = true)
    public long countByRoleId(UUID roleId) {
        return userRepository.countByRoleId(roleId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, Long> userCountsByRole() {
        Map<UUID, Long> counts = new java.util.HashMap<>();
        for (UserRepository.RoleUserCount row : userRepository.countGroupedByRole()) {
            counts.put(row.getRoleId(), row.getTotal());
        }
        return counts;
    }

    /**
     * Paged account search for the admin list. Filtering is expressed as a JPA
     * specification (parameterized, no string-built SQL) and roles are resolved in one
     * batch so the list does not issue a query per row.
     */
    @Transactional(readOnly = true)
    public Page<UserAccount> search(String search, UUID roleId, Boolean active, Pageable pageable) {
        String needle = search == null ? null : "%" + escapeLike(search.toLowerCase(Locale.ROOT)) + "%";
        Specification<User> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (needle != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), needle, '\\'),
                        cb.like(cb.lower(root.get("email")), needle, '\\')));
            }
            if (roleId != null) {
                predicates.add(cb.equal(root.get("roleId"), roleId));
            }
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<User> page = userRepository.findAll(specification, pageable);
        Map<UUID, Role> roles = roleQueryService.findAllByIds(
                page.getContent().stream().map(User::getRoleId).distinct().toList());
        return page.map(user -> toAccount(user, requireRole(roles, user)));
    }

    @Transactional
    public void recordSuccessfulLogin(UUID userId) {
        userRepository.findById(userId).ifPresent(user -> user.recordLogin(Instant.now()));
    }

    @Transactional
    public void changePassword(UUID userId, String newHash) {
        userRepository.findById(userId)
                .orElseThrow(() -> NotFoundException.of("User", userId))
                .changePassword(newHash);
    }

    @Transactional
    public void bumpTokenVersion(UUID userId) {
        userRepository.findById(userId)
                .orElseThrow(() -> NotFoundException.of("User", userId))
                .bumpTokenVersion();
    }

    @Transactional
    public UserAccount create(String name, String email, String passwordHash, UUID roleId) {
        User user = new User(UUID.randomUUID(), normalizeEmail(email), passwordHash, name, roleId, true, 0);
        return toAccount(userRepository.saveAndFlush(user));
    }

    /**
     * Applies the fields that are present and returns the updated account. The caller is
     * responsible for policy checks, token-version bumps and session revocation.
     */
    @Transactional
    public UserAccount update(UUID id, String name, String email, UUID roleId, Boolean active) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> NotFoundException.of("User", id));
        if (name != null) {
            user.rename(name);
        }
        if (email != null) {
            user.changeEmail(normalizeEmail(email));
        }
        if (roleId != null) {
            user.assignRole(roleId);
        }
        if (active != null) {
            if (active) {
                user.activate();
            } else {
                user.deactivate();
            }
        }
        return toAccount(userRepository.saveAndFlush(user));
    }

    @Transactional
    public UUID createBootstrapAdmin(String email, String name, String passwordHash) {
        UUID roleId = roleQueryService.requireIdByCode("super-admin");
        User user = new User(UUID.randomUUID(), normalizeEmail(email), passwordHash, name, roleId, true, 0);
        return userRepository.save(user).getId();
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private UserAccount toAccount(User user) {
        Role role = roleQueryService.findById(user.getRoleId())
                .orElseThrow(() -> new IllegalStateException("Role missing for user " + user.getId()));
        return toAccount(user, role);
    }

    private static Role requireRole(Map<UUID, Role> roles, User user) {
        Role role = roles.get(user.getRoleId());
        if (role == null) {
            throw new IllegalStateException("Role missing for user " + user.getId());
        }
        return role;
    }

    private static UserAccount toAccount(User user, Role role) {
        return new UserAccount(
                user.getId(),
                user.getEmail(),
                user.getName(),
                user.getPasswordHash(),
                role.getId(),
                role.getCode(),
                role.getName(),
                user.isActive(),
                user.getTokenVersion(),
                user.getLastLoginAt(),
                user.getCreatedAt(),
                user.getUpdatedAt());
    }

}
