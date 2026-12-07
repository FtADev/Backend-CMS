package com.cms.webhook.dto;

import java.time.Instant;
import java.util.UUID;

/** Delivery history entry; never contains the payload or any secret. */
public record WebhookDeliveryResponse(
        UUID id,
        String event,
        Integer statusCode,
        boolean succeeded,
        Instant attemptedAt,
        String error,
        int attempt,
        Instant nextRetryAt,
        Integer durationMs) {
}
