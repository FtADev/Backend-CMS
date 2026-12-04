package com.cms.auth.dto;

import com.cms.user.dto.UserResponse;

/** Login response. Tokens travel only in HttpOnly cookies, never in this body. */
public record AuthSessionResponse(UserResponse user) {
}
