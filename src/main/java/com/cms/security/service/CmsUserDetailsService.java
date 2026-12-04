package com.cms.security.service;

import com.cms.permission.service.PermissionQueryService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.user.dto.UserAccount;
import com.cms.user.service.UserAccountService;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Loads the caller and its effective authorities on every request. Nothing about
 * permissions is cached or taken from the token, so a grant change applies immediately.
 */
@Service
public class CmsUserDetailsService {

    private final UserAccountService userAccounts;
    private final PermissionQueryService permissions;

    public CmsUserDetailsService(UserAccountService userAccounts, PermissionQueryService permissions) {
        this.userAccounts = userAccounts;
        this.permissions = permissions;
    }

    public Optional<CurrentUser> loadById(UUID userId) {
        return userAccounts.findById(userId).map(this::toCurrentUser);
    }

    public Optional<CurrentUser> loadByEmail(String email) {
        return userAccounts.findByEmail(email).map(this::toCurrentUser);
    }

    private CurrentUser toCurrentUser(UserAccount account) {
        Set<String> granted = permissions.permissionKeysForRole(account.roleId());
        return new CurrentUser(
                account.id(),
                account.email(),
                account.name(),
                account.roleId(),
                account.roleCode(),
                account.roleName(),
                account.tokenVersion(),
                account.active(),
                granted);
    }
}
