package com.cms.security.filter;

/** Request attribute set by the JWT filter so the entry point can return a precise code. */
public final class AuthFailure {

    public static final String ATTRIBUTE = "cms.auth.failure";

    private AuthFailure() {
    }
}
