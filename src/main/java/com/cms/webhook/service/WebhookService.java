package com.cms.webhook.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.webhook.domain.WebhookEventType;
import com.cms.webhook.dto.CreateWebhookRequest;
import com.cms.webhook.dto.UpdateWebhookRequest;
import com.cms.webhook.dto.WebhookDeliveryResponse;
import com.cms.webhook.dto.WebhookResponse;
import com.cms.webhook.repository.WebhookRepository;
import com.cms.webhook.repository.WebhookRepository.DeliveryRow;
import com.cms.webhook.repository.WebhookRepository.EndpointRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Webhook endpoint lifecycle; delivery itself is always asynchronous and durable. */
@Service
public class WebhookService {

    private static final int LIST_DELIVERIES = 10;
    private static final int DETAIL_DELIVERIES = 50;
    private static final int MAX_PAGE_SIZE = 100;

    private final WebhookRepository webhooks;
    private final WebhookCrypto crypto;
    private final SsrfGuard ssrf;
    private final Events events;

    public WebhookService(WebhookRepository webhooks, WebhookCrypto crypto, SsrfGuard ssrf,
                          Events events) {
        this.webhooks = webhooks;
        this.crypto = crypto;
        this.ssrf = ssrf;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<WebhookResponse> list() {
        return webhooks.findAll().stream().map(row -> toResponse(row, LIST_DELIVERIES, null)).toList();
    }

    @Transactional(readOnly = true)
    public WebhookResponse get(UUID id) {
        return toResponse(require(id), DETAIL_DELIVERIES, null);
    }

    @Transactional
    public WebhookResponse create(CreateWebhookRequest request, CurrentUser actor) {
        crypto.requireConfigured();
        String name = requireText(request.name(), "name", 120);
        String url = validateUrl(request.url());
        List<String> eventTypes = validateEvents(request.events());
        boolean enabled = request.enabled() == null || request.enabled();

        WebhookCrypto.IssuedSecret secret = WebhookCrypto.newSecret();
        UUID id = UUID.randomUUID();
        webhooks.insert(id, name, url, crypto.encrypt(secret.value()), secret.prefix(),
                eventTypes, enabled, actor == null ? null : actor.id());
        events.record("webhook.created", "webhook", id, "Webhook endpoint created",
                Map.of("events", eventTypes.size()));
        return toResponse(require(id), 0, secret.value());
    }

    @Transactional
    public WebhookResponse update(UUID id, UpdateWebhookRequest request, CurrentUser actor) {
        EndpointRow row = lock(id);
        String name = request.name() == null ? row.name()
                : requireText(request.name(), "name", 120);
        String url = request.url() == null ? row.url() : validateUrl(request.url());
        List<String> eventTypes = request.events() == null ? row.events()
                : validateEvents(request.events());
        boolean enabled = request.enabled() == null ? row.enabled() : request.enabled();

        if (webhooks.update(row.id(), name, url, eventTypes, enabled) != 1) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The webhook was modified by someone else. Reload and retry.");
        }
        events.record("webhook.updated", "webhook", id, "Webhook endpoint updated");
        return toResponse(require(id), DETAIL_DELIVERIES, null);
    }

    @Transactional
    public void delete(UUID id, CurrentUser actor) {
        lock(id);
        webhooks.delete(id);
        events.record("webhook.deleted", "webhook", id, "Webhook endpoint deleted");
    }

    @Transactional
    public WebhookResponse rotateSecret(UUID id, CurrentUser actor) {
        lock(id);
        WebhookCrypto.IssuedSecret secret = WebhookCrypto.newSecret();
        webhooks.rotateSecret(id, crypto.encrypt(secret.value()), secret.prefix());
        events.record("webhook.secret_rotated", "webhook", id, "Webhook secret rotated");
        return toResponse(require(id), 0, secret.value());
    }

    @Transactional(readOnly = true)
    public List<WebhookDeliveryResponse> deliveries(UUID id, int page, int size) {
        require(id);
        int boundedPage = Math.max(1, page);
        int boundedSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        return webhooks.deliveries(id, boundedSize, (boundedPage - 1) * boundedSize)
                .stream().map(this::delivery).toList();
    }

    /** Enqueues a signed {@code ping} event; delivery stays on the worker. */
    @Transactional
    public UUID test(UUID id, CurrentUser actor) {
        EndpointRow row = require(id);
        String payload = "{\"id\":\"evt_" + UUID.randomUUID() + "\",\"type\":\"ping\","
                + "\"occurredAt\":\"" + Instant.now() + "\",\"data\":{\"webhookId\":\""
                + row.id() + "\"}}";
        webhooks.enqueue(row.id(), "ping", payload, null);
        events.record("webhook.test_sent", "webhook", id, "Webhook test ping enqueued");
        return webhooks.deliveries(row.id(), 1, 0).stream()
                .findFirst().map(DeliveryRow::id)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR,
                        "The test delivery could not be recorded."));
    }

    /**
     * Redelivery is a new attempt row that points at the original, so the audit trail is
     * never rewritten.
     */
    @Transactional
    public UUID redeliver(UUID deliveryId, CurrentUser actor) {
        DeliveryRow original = webhooks.findDelivery(deliveryId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "The delivery was not found."));
        EndpointRow endpoint = require(original.webhookId());
        if (!endpoint.enabled()) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "The webhook endpoint is disabled; enable it before redelivering.");
        }
        String payload = webhooks.findPayload(deliveryId).orElseThrow(() ->
                new ApiException(ErrorCode.INTERNAL_ERROR, "The delivery payload is missing."));
        webhooks.enqueue(endpoint.id(), original.event(), payload, deliveryId);
        UUID newId = webhooks.deliveries(endpoint.id(), 1, 0).stream().findFirst()
                .map(DeliveryRow::id).orElseThrow(() -> new ApiException(
                        ErrorCode.INTERNAL_ERROR, "The redelivery could not be recorded."));
        events.record("webhook.redelivered", "webhook", endpoint.id(),
                "Webhook delivery redelivered");
        return newId;
    }

    private String validateUrl(String rawUrl) {
        try {
            ssrf.validate(rawUrl);
            return rawUrl.trim();
        } catch (SsrfGuard.SsrfRejectedException ex) {
            throw validation("url", "UNSAFE_URL", ex.getMessage());
        }
    }

    private List<String> validateEvents(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw validation("events", "REQUIRED", "At least one event is required.");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String raw : requested) {
            String value = raw == null ? "" : raw.trim();
            if (WebhookEventType.fromValue(value).isEmpty()) {
                throw validation("events", "UNKNOWN_EVENT", "Unknown event '" + value + "'.");
            }
            unique.add(value);
        }
        if (unique.size() > WebhookEventType.values().length) {
            throw validation("events", "TOO_MANY", "Too many events.");
        }
        return List.copyOf(unique);
    }

    private EndpointRow require(UUID id) {
        return webhooks.findById(id).orElseThrow(() -> new ApiException(
                ErrorCode.NOT_FOUND, "The webhook was not found."));
    }

    private EndpointRow lock(UUID id) {
        return webhooks.findForUpdate(id).orElseThrow(() -> new ApiException(
                ErrorCode.NOT_FOUND, "The webhook was not found."));
    }

    private WebhookResponse toResponse(EndpointRow row, int deliveryLimit, String secret) {
        List<WebhookDeliveryResponse> deliveries = deliveryLimit <= 0 ? List.of()
                : webhooks.deliveries(row.id(), deliveryLimit, 0).stream()
                .map(this::delivery).toList();
        return new WebhookResponse(row.id(), row.name(), row.url(), new ArrayList<>(row.events()),
                row.enabled(), row.secretPrefix(), row.createdAt(), row.lastSuccessAt(),
                row.lastFailureAt(), deliveries, secret);
    }

    private WebhookDeliveryResponse delivery(DeliveryRow row) {
        return new WebhookDeliveryResponse(row.id(), row.event(), row.statusCode(),
                row.succeeded(), row.attemptedAt(), row.error(), row.attempt(),
                row.nextRetryAt(), row.durationMs());
    }

    private String requireText(String value, String field, int max) {
        String text = StringUtils.hasText(value) ? value.trim() : null;
        if (text == null) {
            throw validation(field, "REQUIRED", field + " is required.");
        }
        if (text.length() > max) {
            throw validation(field, "MAX_LENGTH",
                    field + " may contain at most " + max + " characters.");
        }
        return text;
    }

    private ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldError(field, code, message)));
    }
}
