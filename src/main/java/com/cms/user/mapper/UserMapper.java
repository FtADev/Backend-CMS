package com.cms.user.mapper;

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
}
