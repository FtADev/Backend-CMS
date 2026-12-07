package com.cms.activitylog.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * {@code actorId} is the user id or the API-client id. {@code actorLabel} is a snapshot
 * taken at write time, so the entry still reads correctly after the actor is deleted.
 */
public record ActivityLogResponse(
        UUID id,
        String actorId,
        String actorLabel,
        String action,
        String entityType,
        String entityId,
        String summary,
        Map<String, Object> metadata,
        Instant createdAt) {
}
