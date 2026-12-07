package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import com.cms.webhook.repository.WebhookRepository;
import com.cms.webhook.repository.WebhookRepository.ClaimRow;
import com.cms.webhook.repository.WebhookRepository.EndpointRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claims due deliveries and sends them outside any database transaction.
 *
 * <p>The claim statement increments the attempt and leases the row with {@code SKIP
 * LOCKED}, so two instances cannot send the same attempt. The result is written back in a
 * separate short transaction. The row lock is never held across the HTTP call.
 */
@Component
public class WebhookDeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(WebhookDeliveryWorker.class);
    private static final int MAX_ATTEMPTS = 5;
    private static final Duration[] BACKOFF = {
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(15),
            Duration.ofHours(1)
    };

    private final WebhookRepository webhooks;
    private final WebhookProperties properties;
    private final WebhookCrypto crypto;
    private final SsrfGuard ssrf;
    private final WebhookSender sender;

    public WebhookDeliveryWorker(WebhookRepository webhooks, WebhookProperties properties,
                                 WebhookCrypto crypto, SsrfGuard ssrf, WebhookSender sender) {
        this.webhooks = webhooks;
        this.properties = properties;
        this.crypto = crypto;
        this.ssrf = ssrf;
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${cms.webhooks.worker-interval-ms:5000}",
            initialDelayString = "${cms.webhooks.worker-initial-delay-ms:5000}")
    public void tick() {
        if (!properties.workerEnabled()) {
            return;
        }
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.error("webhook_worker_failed type={}", ex.getClass().getSimpleName());
        }
    }

    /** Exposed for tests and for an on-demand drain. */
    public int runOnce() {
        List<ClaimRow> claims = webhooks.claim(properties.claimBatch(),
                properties.claimLease().toMillis());
        int attempted = 0;
        for (ClaimRow claim : claims) {
            attempt(claim);
            attempted++;
        }
        return attempted;
    }

    private void attempt(ClaimRow claim) {
        EndpointRow endpoint = webhooks.findById(claim.webhookId()).orElse(null);
        if (endpoint == null) {
            finish(claim, false, null, "Endpoint not found", 0, null);
            return;
        }
        if (!endpoint.enabled()) {
            finish(claim, false, null, "Endpoint disabled", 0, null);
            return;
        }

        SsrfGuard.Target target;
        try {
            target = ssrf.validate(endpoint.url());
        } catch (SsrfGuard.SsrfRejectedException ex) {
            // A permanently invalid configuration is not retried indefinitely.
            finish(claim, false, null, "Blocked target", 0, null);
            webhooks.recordFailure(endpoint.id());
            log.warn("webhook_ssrf_blocked webhookId={} reason={}", endpoint.id(), ex.getMessage());
            prune(endpoint.id());
            return;
        }

        String secret;
        try {
            secret = crypto.decrypt(endpoint.secretCiphertext());
        } catch (RuntimeException ex) {
            finish(claim, false, null, "Secret unavailable", 0, null);
            webhooks.recordFailure(endpoint.id());
            prune(endpoint.id());
            return;
        }

        byte[] body = claim.payload().getBytes(StandardCharsets.UTF_8);
        long timestamp = Instant.now().getEpochSecond();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Forma-Event", claim.event());
        headers.put("X-Forma-Delivery", claim.id().toString());
        headers.put("X-Forma-Signature",
                "t=" + timestamp + ",v1=" + sign(secret, timestamp, body));

        WebhookSender.Result result = sender.send(target, body, headers);
        if (result.succeeded()) {
            finish(claim, true, result.statusCode(), null, result.durationMs(), null);
            webhooks.recordSuccess(endpoint.id());
        } else {
            Instant next = claim.attempt() >= MAX_ATTEMPTS
                    ? null : Instant.now().plus(BACKOFF[Math.min(claim.attempt() - 1, BACKOFF.length - 1)]);
            Integer status = result.statusCode() > 0 ? result.statusCode() : null;
            finish(claim, false, status, result.error(), result.durationMs(), next);
            webhooks.recordFailure(endpoint.id());
        }
        prune(endpoint.id());
        log.info("webhook_delivery webhookId={} deliveryId={} event={} attempt={} status={} succeeded={}",
                endpoint.id(), claim.id(), claim.event(), claim.attempt(),
                result.statusCode(), result.succeeded());
    }

    private void finish(ClaimRow claim, boolean succeeded, Integer statusCode, String error,
                        long durationMs, Instant nextRetryAt) {
        String safeError = error == null ? null
                : error.substring(0, Math.min(error.length(), 500));
        webhooks.complete(claim.id(), succeeded, statusCode, safeError,
                (int) Math.min(durationMs, Integer.MAX_VALUE), nextRetryAt);
    }

    private void prune(java.util.UUID webhookId) {
        webhooks.pruneHistory(webhookId, properties.historyLimit());
    }

    /** {@code t=<unix>,v1=<hex hmac-sha256(t + "." + exactBodyBytes)>}. */
    static String sign(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            mac.update(body);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (Exception ex) {
            throw new IllegalStateException("Webhook signing failed.", ex);
        }
    }

    /** Constant-time comparison helper kept for signature verification tests. */
    static boolean verify(String secret, long timestamp, byte[] body, String signature) {
        return MessageDigest.isEqual(sign(secret, timestamp, body)
                .getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }
}
