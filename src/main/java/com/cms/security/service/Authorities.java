package com.cms.security.service;

import com.cms.security.jwt.JwtClaims;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Expands stored permission grants into effective authorities. {@code manage} implies
 * every action of its module and any action implies {@code read}; the expansion is
 * computed per request and never stored.
 */
public final class Authorities {

    private static final List<String> ALL_ACTIONS =
            List.of("read", "create", "update", "delete", "publish", "approve", "manage");

    private Authorities() {
    }

    public static Set<String> expand(Collection<String> keys) {
        Set<String> result = new LinkedHashSet<>();
        for (String key : keys) {
            if (key == null) {
                continue;
            }
            String[] parts = key.split(":", 2);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                continue;
            }
            String module = parts[0];
            String action = parts[1];
            result.add(module + ":" + action);
            if ("manage".equals(action)) {
                for (String implied : ALL_ACTIONS) {
                    result.add(module + ":" + implied);
                }
            } else if (!"read".equals(action)) {
                result.add(module + ":read");
            }
        }
        return Set.copyOf(result);
    }

    public static List<GrantedAuthority> granted(Collection<String> keys) {
        return expand(keys).stream()
                .map(org.springframework.security.core.authority.SimpleGrantedAuthority::new)
                .map(GrantedAuthority.class::cast)
                .toList();
    }

    /** The principal stored in the security context; carries no credential. */
    public record CurrentUser(
            java.util.UUID id,
            String email,
            String name,
            java.util.UUID roleId,
            String roleCode,
            String roleName,
            int tokenVersion,
            boolean active,
            Set<String> permissions) {

        public List<GrantedAuthority> authorities() {
            return granted(permissions);
        }
    }

    /** Convenience for logs: never include the email in clear text. */
    public static String describe(JwtClaims claims) {
        return "userId=" + claims.userId() + " familyId=" + claims.familyId();
    }
}
