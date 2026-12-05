package com.cms.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Security configuration. Secrets have no working default: {@code cms.security.jwt.secret}
 * is empty in the base profile, supplied by the environment in prod, and by an explicitly
 * development-only value in {@code application-dev.yml}/{@code application-test.yml}.
 */
@ConfigurationProperties(prefix = "cms.security")
public record SecurityProperties(Jwt jwt, Cookie cookie, Login login, Password password, Reset reset, RateLimit rateLimit) {

    public SecurityProperties {
        jwt = jwt == null ? new Jwt(null, null, null, null, null, null, null) : jwt;
        cookie = cookie == null ? new Cookie(false, null, null) : cookie;
        login = login == null ? new Login(null, null, null) : login;
        password = password == null ? new Password(null, null) : password;
        reset = reset == null ? new Reset(null, false, false) : reset;
        rateLimit = rateLimit == null ? new RateLimit(null, null, null, null, null, null) : rateLimit;
    }

    /** Access-token settings. The refresh grace window is the benign double-submit allowance. */
    public record Jwt(String secret, String issuer, String audience, Duration accessTtl,
                      Duration refreshTtl, Duration clockSkew, Duration refreshGrace) {

        public Jwt {
            issuer = issuer == null ? "forma-cms" : issuer;
            audience = audience == null ? "forma-admin" : audience;
            accessTtl = accessTtl == null ? Duration.ofMinutes(10) : accessTtl;
            refreshTtl = refreshTtl == null ? Duration.ofDays(14) : refreshTtl;
            clockSkew = clockSkew == null ? Duration.ofSeconds(30) : clockSkew;
            refreshGrace = refreshGrace == null ? Duration.ofSeconds(10) : refreshGrace;
        }
    }

    public record Cookie(boolean secure, String sameSite, String domain) {

        public Cookie {
            sameSite = sameSite == null ? "Lax" : sameSite;
        }
    }

    public record Login(Integer maxFailures, Duration failureWindow, Duration lockoutDuration) {

        public Login {
            maxFailures = maxFailures == null ? 5 : maxFailures;
            failureWindow = failureWindow == null ? Duration.ofMinutes(15) : failureWindow;
            lockoutDuration = lockoutDuration == null ? Duration.ofMinutes(15) : lockoutDuration;
        }
    }

    public record Password(Integer minLength, Integer maxBytes) {

        public Password {
            minLength = minLength == null ? 12 : minLength;
            maxBytes = maxBytes == null ? 72 : maxBytes;
        }
    }

    /**
     * Password reset settings. {@code exposeToken} returns the single-use token in admin
     * responses; it is a development affordance because v1 has no email delivery.
     */
    public record Reset(Duration tokenTtl, boolean logTokens, boolean exposeToken) {

        public Reset {
            tokenTtl = tokenTtl == null ? Duration.ofMinutes(30) : tokenTtl;
        }
    }

    public record RateLimit(Integer loginPerIp, Duration loginWindow, Integer refreshPerIp,
                            Duration refreshWindow, Integer forgotPerIp, Duration forgotWindow) {

        public RateLimit {
            loginPerIp = loginPerIp == null ? 10 : loginPerIp;
            loginWindow = loginWindow == null ? Duration.ofMinutes(5) : loginWindow;
            refreshPerIp = refreshPerIp == null ? 60 : refreshPerIp;
            refreshWindow = refreshWindow == null ? Duration.ofMinutes(5) : refreshWindow;
            forgotPerIp = forgotPerIp == null ? 5 : forgotPerIp;
            forgotWindow = forgotWindow == null ? Duration.ofMinutes(15) : forgotWindow;
        }
    }
}
