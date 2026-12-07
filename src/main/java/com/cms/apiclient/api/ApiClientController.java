package com.cms.apiclient.api;

import com.cms.apiclient.dto.ApiClientResponse;
import com.cms.apiclient.dto.CreateApiClientRequest;
import com.cms.apiclient.dto.UpdateApiClientRequest;
import com.cms.apiclient.service.ApiClientService;
import com.cms.common.response.ApiResponse;
import com.cms.security.service.Authorities.CurrentUser;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bearer clients for the public read API. Tokens are shown once, on create/rotate. */
@RestController
@RequestMapping("/api/v1/admin/api-clients")
@Tag(name = "API Clients", description = "Scoped bearer credentials for public delivery")
public class ApiClientController {

    private final ApiClientService clients;

    public ApiClientController(ApiClientService clients) {
        this.clients = clients;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('api-management:read')")
    @Operation(summary = "List API clients (never returns tokens)")
    public ApiResponse<List<ApiClientResponse>> list() {
        return ApiResponse.of(clients.list());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('api-management:read')")
    @Operation(summary = "Get one API client (never returns a token)")
    public ApiResponse<ApiClientResponse> get(@PathVariable UUID id) {
        return ApiResponse.of(clients.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('api-management:create')")
    @Operation(summary = "Create an API client; the token is returned exactly once")
    public ResponseEntity<ApiResponse<ApiClientResponse>> create(
            @RequestBody CreateApiClientRequest request,
            @AuthenticationPrincipal CurrentUser actor) {
        ApiClientResponse created = clients.create(request, actor);
        return ResponseEntity.created(location(created.id())).body(ApiResponse.of(created));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('api-management:update')")
    @Operation(summary = "Update name, description, scopes, status or expiry")
    public ApiResponse<ApiClientResponse> update(@PathVariable UUID id,
                                                 @RequestBody UpdateApiClientRequest request,
                                                 @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(clients.update(id, request, actor));
    }

    @PostMapping("/{id}/rotate")
    @PreAuthorize("hasAuthority('api-management:manage')")
    @Operation(summary = "Rotate the secret; the previous token stops working immediately")
    public ApiResponse<ApiClientResponse> rotate(@PathVariable UUID id,
                                                 @AuthenticationPrincipal CurrentUser actor) {
        return ApiResponse.of(clients.rotate(id, actor));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('api-management:delete')")
    @Operation(summary = "Revoke an API client, keeping the row for audit")
    public ResponseEntity<Void> revoke(@PathVariable UUID id,
                                       @AuthenticationPrincipal CurrentUser actor) {
        clients.revoke(id, actor);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{id}/scopes")
    @PreAuthorize("hasAuthority('api-management:read')")
    @Operation(summary = "Available scope catalog")
    public ApiResponse<List<Map<String, String>>> scopes(@PathVariable UUID id) {
        clients.get(id);
        return ApiResponse.of(clients.scopes());
    }

    private URI location(UUID id) {
        return ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(id).toUri();
    }
}
