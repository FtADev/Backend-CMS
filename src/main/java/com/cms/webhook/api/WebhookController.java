package com.cms.webhook.api;

import com.cms.common.response.ApiResponse;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.webhook.dto.CreateWebhookRequest;
import com.cms.webhook.dto.UpdateWebhookRequest;
import com.cms.webhook.dto.WebhookDeliveryResponse;
import com.cms.webhook.dto.WebhookResponse;
import com.cms.webhook.service.WebhookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Webhook endpoints, one-time secrets, delivery history, test pings and redelivery. */
@RestController
@RequestMapping("/api/v1/admin/webhooks")
@Tag(name = "Webhooks", description = "Signed asynchronous event delivery")
public class WebhookController {

    private final WebhookService webhooks;

    public WebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('webhooks:read')")
    @Operation(summary = "List webhook endpoints with recent deliveries")
    public ApiResponse<List<WebhookResponse>> list() {
        return ApiResponse.of(webhooks.list());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('webhooks:read')")
    @Operation(summary = "Get one webhook endpoint")
    public ApiResponse<WebhookResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(webhooks.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('webhooks:create')")
    @Operation(summary = "Create a webhook; the signing secret is returned exactly once")
    public ResponseEntity<ApiResponse<WebhookResponse>> create(
            @RequestBody CreateWebhookRequest request,
            @AuthenticationPrincipal CurrentUser actor) {
        WebhookResponse created = webhooks.create(request, actor);
        return ResponseEntity.created(location(created.id())).body(ApiResponse.of(created));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('webhooks:update')")
    @Operation(summary = "Update name, URL, event subscriptions or enabled state")
    public ApiResponse<WebhookResponse> update(@PathVariable UUID id,
                                               @RequestBody UpdateWebhookRequest request,
                                               @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(webhooks.update(id, request, actor));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('webhooks:delete')")
    @Operation(summary = "Delete a webhook and its delivery history")
    public ResponseEntity<Void> delete(@PathVariable UUID id,
                                       @AuthenticationPrincipal CurrentUser actor) {
        webhooks.delete(id, actor);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @PostMapping("/{id}/rotate-secret")
    @PreAuthorize("hasAuthority('webhooks:manage')")
    @Operation(summary = "Rotate the signing secret; the new value is returned once")
    public ApiResponse<WebhookResponse> rotateSecret(@PathVariable UUID id,
                                                     @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(webhooks.rotateSecret(id, actor));
    }

    @GetMapping("/{id}/deliveries")
    @PreAuthorize("hasAuthority('webhooks:read')")
    @Operation(summary = "Delivery history, newest first (at most 100 stored)")
    public ApiResponse<List<WebhookDeliveryResponse>> deliveries(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.of(webhooks.deliveries(id, page, size));
    }

    @PostMapping("/{id}/test")
    @PreAuthorize("hasAuthority('webhooks:manage')")
    @Operation(summary = "Enqueue a signed ping event")
    public ResponseEntity<ApiResponse<Map<String, UUID>>> test(
            @PathVariable UUID id,
            @AuthenticationPrincipal CurrentUser actor) {
        UUID deliveryId = webhooks.test(id, actor);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.of(Map.of("deliveryId", deliveryId)));
    }

    @PostMapping("/deliveries/{deliveryId}/redeliver")
    @PreAuthorize("hasAuthority('webhooks:manage')")
    @Operation(summary = "Redeliver a past payload as a new, linked attempt")
    public ResponseEntity<ApiResponse<Map<String, UUID>>> redeliver(
            @PathVariable UUID deliveryId,
            @AuthenticationPrincipal CurrentUser actor) {
        UUID newDeliveryId = webhooks.redeliver(deliveryId, actor);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.of(Map.of("deliveryId", newDeliveryId)));
    }

    private URI location(UUID id) {
        return ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(id).toUri();
    }
}
