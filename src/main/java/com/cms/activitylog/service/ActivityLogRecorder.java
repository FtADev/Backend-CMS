package com.cms.activitylog.service;

import com.cms.activitylog.repository.ActivityLogRepository;
import com.cms.common.event.ActivityEvent;
import com.cms.common.event.MetadataRedactor;
import com.cms.common.web.RequestContext;
import com.cms.security.apiclient.ApiClientAuthenticator.AuthenticatedClient;
import com.cms.security.service.Authorities.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Persists audit rows synchronously inside the publishing transaction. A rolled-back
 * business action therefore leaves no audit row, and a committed action always has one.
 *
 * <p>Metadata is redacted before it is serialized; IP addresses are stored only as a
 * salted hash, and the actor label is snapshotted for deleted users and API clients.
 */
@Component
public class ActivityLogRecorder {

    private final ActivityLogRepository logs;
    private final ObjectMapper objectMapper;

    public ActivityLogRecorder(ActivityLogRepository logs, ObjectMapper objectMapper) {
        this.logs = logs;
        this.objectMapper = objectMapper;
    }

    @EventListener
    public void onActivity(ActivityEvent event) {
        if (event.action() == null || event.action().isBlank()) {
            return;
        }
        Actor actor = resolveActor(event);
        Map<String, Object> metadata = MetadataRedactor.redact(event.metadata());
        logs.insert(new ActivityLogRepository.Row(
                UUID.randomUUID(),
                actor.userId(),
                actor.apiClientId(),
                actor.label(),
                truncate(event.action(), 64),
                truncate(event.entityType(), 64),
                truncate(event.entityId(), 64),
                truncate(event.summary(), 300),
                serialize(metadata),
                RequestContext.currentIpHash(),
                truncate(RequestContext.currentRequestId(), 64),
                Instant.now()));
    }

    private Actor resolveActor(ActivityEvent event) {
        if (event.actorUserId() != null) {
            String label = event.actorLabel() == null ? "User" : truncate(event.actorLabel(), 160);
            return new Actor(event.actorUserId(), null, label);
        }
        String override = event.actorLabel();
        if (override != null && !override.isBlank()) {
            return new Actor(null, null, truncate(override, 160));
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            return new Actor(user.id(), null, truncate(user.name(), 160));
        }
        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedClient client) {
            return new Actor(null, client.id(), truncate("API client: " + client.name(), 160));
        }
        return new Actor(null, null, "System");
    }

    private String serialize(Map<String, Object> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception ex) {
            throw new IllegalStateException("Activity metadata could not be serialized.", ex);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record Actor(UUID userId, UUID apiClientId, String label) {
    }
}
