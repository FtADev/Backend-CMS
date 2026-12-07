package com.cms.webhook.service;

import com.cms.common.event.ActivityEvent;
import com.cms.common.event.MetadataRedactor;
import com.cms.webhook.domain.WebhookEventType;
import com.cms.webhook.repository.WebhookRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transactional outbox. The listener runs synchronously inside the business transaction,
 * so a rolled-back action leaves no delivery row, and a committed action always has one.
 * HTTP delivery happens later on the worker, never on the request thread.
 */
@Component
public class WebhookOutbox {

    private static final Logger log = LoggerFactory.getLogger(WebhookOutbox.class);
    private static final int MAX_PAYLOAD_CHARS = 16 * 1024;

    private final WebhookRepository webhooks;
    private final ObjectMapper objectMapper;

    public WebhookOutbox(WebhookRepository webhooks, ObjectMapper objectMapper) {
        this.webhooks = webhooks;
        this.objectMapper = objectMapper;
    }

    @EventListener
    public void onActivity(ActivityEvent event) {
        WebhookEventType type = WebhookEventType.fromAction(event.action()).orElse(null);
        if (type == null) {
            return;
        }
        List<UUID> endpoints = webhooks.findEnabledForEvent(type.value());
        if (endpoints.isEmpty()) {
            return;
        }
        String payload = envelope(type, event);
        if (payload == null) {
            return;
        }
        for (UUID endpoint : endpoints) {
            webhooks.enqueue(endpoint, type.value(), payload, null);
        }
    }

    /**
     * Public identifiers and redacted metadata only. No draft content, user records,
     * tokens or request bodies ever enter a webhook payload.
     */
    private String envelope(WebhookEventType type, ActivityEvent event) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            if (event.entityType() != null) {
                data.put("entityType", event.entityType());
            }
            if (event.entityId() != null) {
                data.put("entityId", event.entityId());
            }
            data.putAll(MetadataRedactor.redact(event.metadata()));
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("id", "evt_" + UUID.randomUUID());
            envelope.put("type", type.value());
            envelope.put("occurredAt", Instant.now().toString());
            envelope.put("data", data);
            String json = objectMapper.writeValueAsString(envelope);
            if (json.length() > MAX_PAYLOAD_CHARS) {
                log.warn("webhook_payload_too_large event={} length={}", type.value(), json.length());
                return null;
            }
            return json;
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "A webhook payload could not be serialized for " + type.value(), ex);
        }
    }
}
