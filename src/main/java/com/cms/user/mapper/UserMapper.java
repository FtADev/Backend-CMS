package com.cms.user.mapper;

import com.cms.user.dto.AdminUserResponse;
import com.cms.user.dto.UserAccount;
import com.cms.user.dto.UserResponse;

public final class UserMapper {

    private UserMapper() {
    }

    public static UserResponse toResponse(UserAccount account) {
        return new UserResponse(
                account.id(),
                account.name(),
                account.email(),
                account.roleCode(),
                account.roleName(),
                account.active(),
                account.createdAt(),
                account.updatedAt(),
                account.lastLoginAt());
    }

    public static AdminUserResponse toAdminResponse(UserAccount account, String activationToken) {
        return new AdminUserResponse(
                account.id(),
                account.name(),
                account.email(),
                account.roleCode(),
                account.roleName(),
                account.active(),
                account.createdAt(),
                account.updatedAt(),
                account.lastLoginAt(),
                activationToken);
    }
}
