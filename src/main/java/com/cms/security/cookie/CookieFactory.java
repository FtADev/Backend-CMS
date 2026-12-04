package com.cms.security.cookie;

import com.cms.security.SecurityProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The single place cookie attributes are decided. Refresh cookies are scoped to
 * {@code /api/v1/auth} so they are not sent with content requests.
 */
@Component
public class CookieFactory {

    public static final String ACCESS_COOKIE = "forma_at";
    public static final String REFRESH_COOKIE = "forma_rt";
    public static final String CSRF_COOKIE = "XSRF-TOKEN";
    private static final String REFRESH_PATH = "/api/v1/auth";

    private final SecurityProperties.Cookie properties;

    public CookieFactory(SecurityProperties properties) {
        this.properties = properties.cookie();
    }

    public ResponseCookie accessToken(String token, Duration maxAge) {
        return base(ACCESS_COOKIE, token, "/", maxAge).build();
    }

    public ResponseCookie refreshToken(String token, Duration maxAge) {
        return base(REFRESH_COOKIE, token, REFRESH_PATH, maxAge).build();
    }

    public ResponseCookie clearAccessToken() {
        return base(ACCESS_COOKIE, "", "/", Duration.ZERO).build();
    }

    public ResponseCookie clearRefreshToken() {
        return base(REFRESH_COOKIE, "", REFRESH_PATH, Duration.ZERO).build();
    }

    public static String read(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private ResponseCookie.ResponseCookieBuilder base(String name, String value, String path, Duration maxAge) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(path)
                .maxAge(maxAge);
        if (properties.domain() != null && !properties.domain().isBlank()) {
            builder.domain(properties.domain());
        }
        return builder;
    }
}
