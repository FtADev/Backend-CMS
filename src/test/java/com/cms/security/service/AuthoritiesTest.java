package com.cms.security.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AuthoritiesTest {

    @Test
    void manageImpliesEveryActionOfTheModule() {
        assertThat(Authorities.expand(List.of("roles:manage")))
                .containsExactlyInAnyOrder(
                        "roles:read", "roles:create", "roles:update", "roles:delete",
                        "roles:publish", "roles:approve", "roles:manage");
    }

    @Test
    void writeActionsImplyRead() {
        assertThat(Authorities.expand(List.of("media:create")))
                .containsExactlyInAnyOrder("media:create", "media:read");
    }

    @Test
    void readAloneDoesNotImplyAnythingElse() {
        assertThat(Authorities.expand(List.of("content:read"))).containsExactly("content:read");
    }

    @Test
    void malformedKeysAreIgnored() {
        assertThat(Authorities.expand(List.of("content", "content:", ":read", ""))).isEmpty();
    }

    @Test
    void grantedAuthoritiesAreSpringAuthorities() {
        Set<String> names = Authorities.granted(List.of("content:publish")).stream()
                .map(authority -> authority.getAuthority())
                .collect(java.util.stream.Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("content:publish", "content:read");
    }
}
