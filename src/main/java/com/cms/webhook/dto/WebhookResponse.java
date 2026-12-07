package com.cms.webhook.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The frontend {@code Webhook}. {@code secret} is present only in the create and
 * rotate-secret responses; every other response exposes just {@code secretPrefix}.
 */
public record WebhookResponse(
        UUID id,
        String name,
        String url,
        List<String> events,
        boolean enabled,
        String secretPrefix,
        Instant createdAt,
        Instant lastSuccessAt,
        Instant lastFailureAt,
        List<WebhookDeliveryResponse> deliveries,
        String secret) {
}
