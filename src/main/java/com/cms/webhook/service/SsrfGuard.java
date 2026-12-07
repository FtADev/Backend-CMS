package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SSRF guard. Runs at endpoint creation/update and again immediately before every delivery.
 *
 * <p>Rules: HTTPS only; no credentials; no fragments; a hostname (not a bare private IP);
 * optional host allowlist; every resolved address must be public. The returned
 * {@link Target} carries the validated addresses so the sender connects to an address that
 * was checked, which removes the resolve-then-connect rebinding window.
 */
@Component
public class SsrfGuard {

    private static final Pattern HOSTNAME =
            Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    private static final Set<Integer> ALLOWED_PORTS = Set.of(443);

    private final WebhookProperties properties;

    public SsrfGuard(WebhookProperties properties) {
        this.properties = properties;
    }

    public Target validate(String rawUrl) {
        URI uri = parse(rawUrl);
        String host = normalizeHost(uri.getHost());
        int port = uri.getPort() == -1 ? 443 : uri.getPort();

        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw reject("Webhook URLs must use https.");
        }
        if (uri.getUserInfo() != null) {
            throw reject("Webhook URLs must not contain credentials.");
        }
        if (uri.getFragment() != null) {
            throw reject("Webhook URLs must not contain a fragment.");
        }
        if (StringUtils.hasText(uri.getRawQuery()) && uri.getRawQuery().length() > 2048) {
            throw reject("Webhook URL query is too long.");
        }
        if (uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().length() > 2000) {
            throw reject("Webhook URL must have a path of at most 2000 characters.");
        }

        List<String> allowlist = properties.hostAllowlist();
        if (!allowlist.isEmpty() && allowlist.stream().noneMatch(entry ->
                entry.equals(host) || entry.equals(host + ":" + port))) {
            throw reject("The webhook host is not in cms.webhooks.allowed-hosts.");
        }
        if (!properties.allowPrivateTargets()) {
            if (!ALLOWED_PORTS.contains(port)) {
                throw reject("Webhook URLs must use port 443.");
            }
            if (!HOSTNAME.matcher(host).matches()) {
                throw reject("Webhook URLs must use a public hostname, not an IP literal.");
            }
        }

        List<InetAddress> addresses;
        try {
            addresses = new ArrayList<>(List.of(InetAddress.getAllByName(host)));
        } catch (UnknownHostException ex) {
            throw reject("The webhook host could not be resolved.");
        }
        if (addresses.isEmpty()) {
            throw reject("The webhook host could not be resolved.");
        }
        if (!properties.allowPrivateTargets()) {
            for (InetAddress address : addresses) {
                if (!isPublic(address)) {
                    throw reject("The webhook host resolves to a prohibited address.");
                }
            }
        }

        boolean defaultPort = port == 443;
        String hostHeader = host + (defaultPort ? "" : ":" + port);
        String requestTarget = uri.getRawPath()
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        return new Target(host, port, hostHeader, requestTarget, List.copyOf(addresses));
    }

    public boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            // 0.0.0.0/8, 100.64/10 (CGNAT), 192.0.0/24, 198.18/15, 240/4 reserved
            if (first == 0 || first >= 240) {
                return false;
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return false;
            }
            if (first == 192 && second == 0 && (bytes[2] & 0xFF) == 0) {
                return false;
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return false;
            }
            // Cloud metadata endpoints in link-local space are already covered.
            return true;
        }
        if (address instanceof Inet6Address) {
            int first = bytes[0] & 0xFF;
            // fc00::/7 unique local, fe80::/10 link local (also caught above)
            if ((first & 0xFE) == 0xFC || (first & 0xFF) == 0xFE) {
                return false;
            }
            // IPv4-mapped ::ffff:a.b.c.d — validate the embedded IPv4 address.
            if (isMapped(bytes)) {
                try {
                    byte[] ipv4 = {bytes[12], bytes[13], bytes[14], bytes[15]};
                    return isPublic(InetAddress.getByAddress(ipv4));
                } catch (UnknownHostException ex) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isMapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    private static URI parse(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw reject("A webhook URL is required.");
        }
        try {
            URI uri = new URI(rawUrl.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw reject("The webhook URL is malformed.");
            }
            return uri;
        } catch (java.net.URISyntaxException ex) {
            throw reject("The webhook URL is malformed.");
        }
    }

    private static String normalizeHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        try {
            return IDN.toASCII(normalized);
        } catch (IllegalArgumentException ex) {
            throw reject("The webhook host is invalid.");
        }
    }

    private static SsrfRejectedException reject(String message) {
        return new SsrfRejectedException(message);
    }

    /** A validated destination; the sender connects to one of these exact addresses. */
    public record Target(String host, int port, String hostHeader, String requestTarget,
                         List<InetAddress> addresses) {
    }

    public static class SsrfRejectedException extends RuntimeException {
        public SsrfRejectedException(String message) {
            super(message);
        }
    }
}
