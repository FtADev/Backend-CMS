package com.cms.user.service;

import com.cms.common.exception.NotFoundException;
import com.cms.role.domain.Role;
import com.cms.role.service.RoleQueryService;
import com.cms.user.domain.User;
import com.cms.user.dto.UserAccount;
import com.cms.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Account persistence owned by the {@code user} module. Other modules (auth, security)
 * use this service, never {@link UserRepository} directly.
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
    public boolean existsByEmail(String email) {
        return userRepository.existsByEmail(normalizeEmail(email));
    }

    @Transactional(readOnly = true)
    public long count() {
        return userRepository.count();
    }

    @Transactional
    public void recordSuccessfulLogin(UUID userId) {
        userRepository.findById(userId).ifPresent(user -> user.recordLogin(Instant.now()));
    }

    @Transactional
    public void changePassword(UUID userId, String newHash) {
        userRepository.findById(userId)
                .orElseThrow(() -> NotFoundException.of("User", userId))
                .changePassword(newHash, Instant.now());
    }

    @Transactional
    public void bumpTokenVersion(UUID userId) {
        userRepository.findById(userId)
                .orElseThrow(() -> NotFoundException.of("User", userId))
                .bumpTokenVersion(Instant.now());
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

    private UserAccount toAccount(User user) {
        Role role = roleQueryService.findById(user.getRoleId())
                .orElseThrow(() -> new IllegalStateException("Role missing for user " + user.getId()));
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
