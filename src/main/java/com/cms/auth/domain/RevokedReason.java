package com.cms.auth.domain;

public enum RevokedReason {
    LOGOUT,
    ROTATED,
    REUSE_DETECTED,
    PASSWORD_CHANGED,
    ADMIN_REVOKED,
    ACCOUNT_DISABLED
}
