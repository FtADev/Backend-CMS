package com.cms.user.service;

import com.cms.auth.domain.RevokedReason;
import com.cms.auth.service.PasswordPolicy;
import com.cms.auth.service.PasswordResetService;
import com.cms.auth.service.RefreshTokenService;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.common.response.PageResponse;
import com.cms.permission.service.GrantGuard;
import com.cms.permission.service.PermissionGrantService;
import com.cms.role.domain.Role;
import com.cms.security.SecurityProperties;
import com.cms.role.service.RoleQueryService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.user.dto.AdminUserResponse;
import com.cms.user.dto.CreateUserRequest;
import com.cms.user.dto.IssuedTokenResponse;
import com.cms.common.event.Events;
import com.cms.user.dto.UpdateUserRequest;
import com.cms.user.dto.UserAccount;
import com.cms.user.dto.UserResponse;
import com.cms.user.mapper.UserMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Administrative account operations. Permission gates live on the controller; this
 * service adds the context rules a permission alone cannot express: self-modification
 * protection, the anti-escalation grant guard, credential-epoch bumps and session
 * revocation.
 */
@Service
public class UserAdminService {

    private final UserAccountService userAccounts;
    private final RoleQueryService roles;
    private final PermissionGrantService permissionGrants;
    private final GrantGuard grantGuard;
    private final RefreshTokenService refreshTokens;
    private final PasswordResetService passwordResets;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final SecurityProperties securityProperties;
    private final Events events;

    public UserAdminService(UserAccountService userAccounts,
                            RoleQueryService roles,
                            PermissionGrantService permissionGrants,
                            GrantGuard grantGuard,
                            RefreshTokenService refreshTokens,
                            PasswordResetService passwordResets,
                            PasswordPolicy passwordPolicy,
                            PasswordEncoder passwordEncoder,
                            SecurityProperties securityProperties,
                            Events events) {
        this.userAccounts = userAccounts;
        this.roles = roles;
        this.permissionGrants = permissionGrants;
        this.grantGuard = grantGuard;
        this.refreshTokens = refreshTokens;
        this.passwordResets = passwordResets;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.securityProperties = securityProperties;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> search(String search, String roleCode, Boolean active, Pageable pageable) {
        UUID roleId = null;
        if (roleCode != null && !roleCode.isBlank()) {
            roleId = requireRole(roleCode).getId();
        }
        Page<UserAccount> page = userAccounts.search(trimToNull(search), roleId, active, pageable);
        return PageResponse.of(
                page.getContent().stream().map(UserMapper::toResponse).toList(),
                pageable,
                page.getTotalElements());
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return UserMapper.toResponse(userAccounts.requireById(id));
    }

    @Transactional
    public AdminUserResponse create(CreateUserRequest request, CurrentUser caller) {
        String email = UserAccountService.normalizeEmail(request.email());
        if (userAccounts.existsByEmail(email)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "A user with that email already exists.");
        }

        Role role = requireRole(request.roleId());
        grantGuard.requireGrantable(caller, permissionGrants.keysForRole(role.getId()));

        boolean hasPassword = request.password() != null && !request.password().isBlank();
        if (hasPassword) {
            passwordPolicy.validate(request.password(), email, "password");
        }

        // BCrypt rejects inputs over 72 bytes, so the unusable value stays short and random.
        String hash = hasPassword
                ? passwordEncoder.encode(request.password())
                : passwordEncoder.encode("unusable-" + UUID.randomUUID());
        UserAccount created = userAccounts.create(request.name().trim(), email, hash, role.getId());

        String activationToken = null;
        if (!hasPassword) {
            PasswordResetService.IssuedResetToken issued = passwordResets.issueForUser(created.id());
            activationToken = exposeResetTokens() ? issued.rawToken() : null;
        }
        events.record("user.created", "user", created.id(), "User created",
                Map.of("role", role.getCode()));
        return UserMapper.toAdminResponse(created, activationToken);
    }

    @Transactional
    public UserResponse update(UUID id, UpdateUserRequest request, CurrentUser caller) {
        UserAccount target = userAccounts.requireById(id);
        boolean self = target.id().equals(caller.id());

        Role requestedRole = request.roleId() == null ? null : requireRole(request.roleId());
        boolean roleChanged = requestedRole != null && !requestedRole.getId().equals(target.roleId());
        boolean activeChanged = request.active() != null && request.active() != target.active();

        if (self && (roleChanged || activeChanged)) {
            throw selfModification();
        }
        if (roleChanged) {
            grantGuard.requireGrantable(caller, permissionGrants.keysForRole(requestedRole.getId()));
        }

        String name = null;
        if (request.name() != null) {
            name = request.name().trim();
            if (name.isEmpty()) {
                throw validation("name", "REQUIRED", "Name must not be blank.");
            }
        }

        String email = null;
        if (request.email() != null) {
            email = UserAccountService.normalizeEmail(request.email());
            if (!email.equals(target.email()) && userAccounts.existsByEmail(email)) {
                throw new ApiException(ErrorCode.DUPLICATE_KEY, "A user with that email already exists.");
            }
        }

        UserAccount updated = userAccounts.update(
                id,
                name,
                email,
                requestedRole == null ? null : requestedRole.getId(),
                request.active());

        if (roleChanged) {
            // A role change ends existing access tokens; the refresh flow picks up the new role.
            userAccounts.bumpTokenVersion(id);
        }
        if (activeChanged && !request.active()) {
            userAccounts.bumpTokenVersion(id);
            refreshTokens.revokeAllSessions(id, RevokedReason.ACCOUNT_DISABLED);
        }
        events.record("user.updated", "user", id, "User updated",
                Map.of("roleChanged", roleChanged, "activeChanged", activeChanged));
        return UserMapper.toResponse(updated);
    }

    /** Soft delete: the row is kept, the account is deactivated and every session ends. */
    @Transactional
    public void delete(UUID id, CurrentUser caller) {
        UserAccount target = userAccounts.requireById(id);
        if (target.id().equals(caller.id())) {
            throw selfModification();
        }
        if (!target.active()) {
            return;
        }
        userAccounts.update(id, null, null, null, false);
        userAccounts.bumpTokenVersion(id);
        refreshTokens.revokeAllSessions(id, RevokedReason.ACCOUNT_DISABLED);
        events.record("user.updated", "user", id, "User deactivated");
    }

    @Transactional
    public void revokeSessions(UUID id) {
        userAccounts.requireById(id);
        userAccounts.bumpTokenVersion(id);
        refreshTokens.revokeAllSessions(id, RevokedReason.ADMIN_REVOKED);
    }

    /** Admin-initiated reset; the single-use token is exposed only in development. */
    @Transactional
    public IssuedTokenResponse resetPassword(UUID id) {
        userAccounts.requireById(id);
        PasswordResetService.IssuedResetToken issued = passwordResets.issueForUser(id);
        return new IssuedTokenResponse(exposeResetTokens() ? issued.rawToken() : null, issued.expiresAt());
    }

    private boolean exposeResetTokens() {
        return securityProperties.reset().exposeToken();
    }

    private Role requireRole(String roleCode) {
        String code = roleCode.trim().toLowerCase(Locale.ROOT);
        return roles.findByCode(code).orElseThrow(() -> validation(
                "roleId", "UNKNOWN_ROLE", "Role '" + roleCode + "' does not exist."));
    }

    private static ApiException selfModification() {
        return new ApiException(ErrorCode.SELF_MODIFICATION_FORBIDDEN,
                "You cannot change your own role, deactivate your own account or delete yourself.");
    }

    private static ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Request validation failed.",
                List.of(new FieldError(field, code, message)));
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
