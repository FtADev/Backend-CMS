package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Webhook configuration. {@code encryptionKey} is the base64 form of a 32-byte AES key and
 * is required in production; {@code trustAllTls} and {@code allowPrivateTargets} exist only
 * so the integration suite can use a local HTTPS server and are rejected in production.
 */
@ConfigurationProperties(prefix = "cms.webhooks")
public record WebhookProperties(
        String encryptionKey,
        Boolean workerEnabled,
        Long workerIntervalMs,
        Integer claimBatch,
        Duration claimLease,
        Integer historyLimit,
        Duration retention,
        String allowedHosts,
        Duration connectTimeout,
        Duration requestTimeout,
        Boolean trustAllTls,
        Boolean allowPrivateTargets) {

    public WebhookProperties {
        workerEnabled = workerEnabled == null || workerEnabled;
        workerIntervalMs = workerIntervalMs == null || workerIntervalMs <= 0
                ? 5_000L : workerIntervalMs;
        claimBatch = claimBatch == null || claimBatch <= 0 ? 20 : Math.min(claimBatch, 200);
        claimLease = claimLease == null || claimLease.isZero() ? Duration.ofMinutes(2) : claimLease;
        historyLimit = historyLimit == null || historyLimit <= 0 ? 100 : historyLimit;
        retention = retention == null || retention.isZero() ? Duration.ofDays(30) : retention;
        connectTimeout = connectTimeout == null || connectTimeout.isZero()
                ? Duration.ofSeconds(3) : connectTimeout;
        requestTimeout = requestTimeout == null || requestTimeout.isZero()
                ? Duration.ofSeconds(5) : requestTimeout;
        trustAllTls = trustAllTls != null && trustAllTls;
        allowPrivateTargets = allowPrivateTargets != null && allowPrivateTargets;
    }

    /** Parsed {@code cms.webhooks.allowed-hosts}; empty means "no host allowlist". */
    public List<String> hostAllowlist() {
        if (allowedHosts == null || allowedHosts.isBlank()) {
            return List.of();
        }
        return Arrays.stream(allowedHosts.split(","))
                .map(String::trim)
                .filter(host -> !host.isEmpty())
                .map(host -> host.toLowerCase(java.util.Locale.ROOT))
                .toList();
    }
}
