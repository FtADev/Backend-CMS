package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SsrfGuardTest {

    private final SsrfGuard guard = new SsrfGuard(properties(false, null));

    @Test
    void rejectsNonHttpsAndMalformedUrls() {
        assertThatThrownBy(() -> guard.validate("http://example.com/hook"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class)
                .hasMessageContaining("https");
        assertThatThrownBy(() -> guard.validate("https://user:pass@example.com/hook"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class)
                .hasMessageContaining("credentials");
        assertThatThrownBy(() -> guard.validate("not a url"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class);
        assertThatThrownBy(() -> guard.validate("https://example.com:8443/hook"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class)
                .hasMessageContaining("443");
        assertThatThrownBy(() -> guard.validate("https://127.0.0.1/hook"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class);
    }

    @Test
    void rejectsEveryProhibitedIpv4Range() throws Exception {
        for (String address : new String[]{
                "127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.1.1", "169.254.169.254",
                "0.0.0.0", "224.0.0.1", "100.64.0.1", "198.18.0.1", "240.0.0.1"}) {
            assertThat(guard.isPublic(InetAddress.getByName(address)))
                    .as("address %s", address).isFalse();
        }
    }

    @Test
    void rejectsProhibitedIpv6AndMappedIpv4Addresses() throws Exception {
        for (String address : new String[]{
                "::1", "fc00::1", "fd12:3456::1", "fe80::1", "::",
                "::ffff:127.0.0.1", "::ffff:10.0.0.1"}) {
            assertThat(guard.isPublic(InetAddress.getByName(address)))
                    .as("address %s", address).isFalse();
        }
    }

    @Test
    void acceptsPublicAddresses() throws Exception {
        assertThat(guard.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(guard.isPublic(InetAddress.getByName("93.184.216.34"))).isTrue();
        assertThat(guard.isPublic(InetAddress.getByName("2606:4700::1111"))).isTrue();
    }

    @Test
    void enforcesTheHostAllowlistWhenConfigured() {
        SsrfGuard restricted = new SsrfGuard(properties(false, "hooks.example.com"));
        assertThatThrownBy(() -> restricted.validate("https://other.example.com/hook"))
                .isInstanceOf(SsrfGuard.SsrfRejectedException.class)
                .hasMessageContaining("allowed-hosts");
    }

    private static WebhookProperties properties(boolean allowPrivate, String allowedHosts) {
        return new WebhookProperties(null, null, null, null, null, null, Duration.ofDays(30),
                allowedHosts, null, null, false, allowPrivate);
    }
}
