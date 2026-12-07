package com.cms.apiclient.service;

import com.cms.apiclient.domain.ApiClientScope;
import com.cms.apiclient.dto.ApiClientResponse;
import com.cms.apiclient.dto.CreateApiClientRequest;
import com.cms.apiclient.dto.UpdateApiClientRequest;
import com.cms.apiclient.repository.ApiClientRepository;
import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.security.apiclient.ApiClientAuthenticator;
import com.cms.security.service.Authorities.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * API-client lifecycle and bearer authentication. Secrets exist in memory only while a
 * token is issued; the database keeps a SHA-256 and a display prefix.
 */
@Service
public class ApiClientService implements ApiClientAuthenticator {

    private static final int MAX_TOKEN_LENGTH = 128;
    private static final Set<String> WRITABLE_STATUSES = Set.of("ACTIVE", "INACTIVE");

    private final ApiClientRepository clients;
    private final Events events;

    public ApiClientService(ApiClientRepository clients, Events events) {
        this.clients = clients;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<ApiClientResponse> list() {
        return clients.findAll().stream().map(row -> toResponse(row, null)).toList();
    }

    @Transactional(readOnly = true)
    public ApiClientResponse get(UUID id) {
        return toResponse(require(id), null);
    }

    @Transactional(readOnly = true)
    public List<Map<String, String>> scopes() {
        return ApiClientScope.catalog();
    }

    @Transactional
    public ApiClientResponse create(CreateApiClientRequest request, CurrentUser actor) {
        String name = requireText(request.name(), "name", 120);
        String description = optionalText(request.description(), "description", 500);
        List<String> scopes = validateScopes(request.scopes());
        Instant expiresAt = validateExpiry(request.expiresAt());

        ApiClientTokens.Issued issued = ApiClientTokens.issue();
        ApiClientRepository.Row row = new ApiClientRepository.Row(UUID.randomUUID(), name,
                description, issued.publicId(), issued.secretHash(), issued.tokenPrefix(),
                scopes, "ACTIVE", expiresAt, null, null, Instant.now(), Instant.now());
        clients.insert(row, actor == null ? null : actor.id());
        events.record("apiclient.created", "api-client", row.id(), "API client created",
                Map.of("name", name, "scopes", scopes.size()));
        return toResponse(clients.findById(row.id()).orElse(row), issued.rawToken());
    }

    @Transactional
    public ApiClientResponse update(UUID id, UpdateApiClientRequest request, CurrentUser actor) {
        ApiClientRepository.Row row = clients.findForUpdate(id)
                .orElseThrow(() -> notFound());
        if ("REVOKED".equals(row.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "A revoked API client cannot be updated.");
        }
        String name = request.name() == null ? row.name()
                : requireText(request.name(), "name", 120);
        String description = request.description() == null ? row.description()
                : optionalText(request.description(), "description", 500);
        List<String> scopes = request.scopes() == null ? row.scopes()
                : validateScopes(request.scopes());
        String status = request.status() == null ? row.status()
                : validateStatus(request.status());
        Instant expiresAt = request.expiresAt() == null ? row.expiresAt()
                : validateExpiry(request.expiresAt());

        clients.update(row.id(), name, description, scopes, status, expiresAt);
        events.record("apiclient.updated", "api-client", row.id(), "API client updated");
        return toResponse(require(id), null);
    }

    /** Replaces the secret; the previous token stops authenticating immediately. */
    @Transactional
    public ApiClientResponse rotate(UUID id, CurrentUser actor) {
        ApiClientRepository.Row row = clients.findForUpdate(id)
                .orElseThrow(() -> notFound());
        if ("REVOKED".equals(row.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "A revoked API client cannot be rotated.");
        }
        ApiClientTokens.Issued issued = ApiClientTokens.rotate(row.publicId());
        clients.rotate(row.id(), issued.secretHash(), issued.tokenPrefix());
        events.record("apiclient.rotated", "api-client", row.id(), "API client secret rotated");
        return toResponse(require(id), issued.rawToken());
    }

    /** Revocation keeps the row for audit; the credential stops working immediately. */
    @Transactional
    public void revoke(UUID id, CurrentUser actor) {
        ApiClientRepository.Row row = clients.findForUpdate(id)
                .orElseThrow(() -> notFound());
        if ("REVOKED".equals(row.status())) {
            return;
        }
        clients.revoke(row.id());
        events.record("apiclient.revoked", "api-client", row.id(), "API client revoked");
    }

    /**
     * Validates a bearer token. Every failure path returns empty, so a malformed,
     * expired, inactive or revoked credential can never authenticate and never falls
     * through as anonymous access.
     */
    @Override
    @Transactional
    public Optional<AuthenticatedClient> authenticate(String rawToken) {
        if (rawToken == null || rawToken.length() > maxTokenLength()) {
            return Optional.empty();
        }
        Optional<String> publicId = ApiClientTokens.parsePublicId(rawToken);
        if (publicId.isEmpty()) {
            return Optional.empty();
        }
        Optional<ApiClientRepository.Row> found = clients.findByPublicId(publicId.get());
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ApiClientRepository.Row row = found.get();
        if (!"ACTIVE".equals(row.status())) {
            return Optional.empty();
        }
        if (row.expiresAt() != null && !row.expiresAt().isAfter(Instant.now())) {
            return Optional.empty();
        }
        if (!ApiClientTokens.matches(rawToken, row.secretHash())) {
            return Optional.empty();
        }
        clients.touchLastUsed(row.id());
        return Optional.of(new AuthenticatedClient(row.id(), row.publicId(), row.name(),
                Set.copyOf(row.scopes())));
    }

    @Override
    public int maxTokenLength() {
        return MAX_TOKEN_LENGTH;
    }

    private List<String> validateScopes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw validation("scopes", "REQUIRED", "At least one scope is required.");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String raw : requested) {
            String value = raw == null ? "" : raw.trim();
            if (ApiClientScope.fromValue(value).isEmpty()) {
                throw validation("scopes", "UNKNOWN_SCOPE", "Unknown scope '" + value + "'.");
            }
            unique.add(value);
        }
        if (unique.size() > 10) {
            throw validation("scopes", "TOO_MANY", "At most 10 scopes may be granted.");
        }
        return List.copyOf(unique);
    }

    private Instant validateExpiry(Instant expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw validation("expiresAt", "IN_THE_PAST", "expiresAt must be in the future.");
        }
        return expiresAt;
    }

    private String validateStatus(String raw) {
        String status = raw.trim().toUpperCase(Locale.ROOT);
        if (!WRITABLE_STATUSES.contains(status)) {
            throw validation("status", "INVALID_STATUS",
                    "status must be Active or Inactive; use DELETE to revoke.");
        }
        return status;
    }

    private ApiClientRepository.Row require(UUID id) {
        return clients.findById(id).orElseThrow(this::notFound);
    }

    private ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND, "The API client was not found.");
    }

    private ApiClientResponse toResponse(ApiClientRepository.Row row, String token) {
        return new ApiClientResponse(row.id(), row.name(), row.description(),
                new ArrayList<>(row.scopes()), wireStatus(row.status()), row.tokenPrefix(),
                row.expiresAt(), row.lastUsedAt(), row.revokedAt(), row.createdAt(), token);
    }

    private String wireStatus(String status) {
        return switch (status) {
            case "ACTIVE" -> "Active";
            case "INACTIVE" -> "Inactive";
            case "REVOKED" -> "Revoked";
            default -> status;
        };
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

    private String optionalText(String value, String field, int max) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String text = value.trim();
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
