package com.cms.common.event;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The single cross-module business event. Business modules publish it; the
 * {@code activitylog} and {@code webhook} modules consume it. It deliberately carries no
 * module types, so no business module imports either consumer.
 *
 * <p>Events are published inside the business transaction. Recording the audit row and
 * the durable webhook work therefore commits or rolls back with the business change.
 * The payload is a small, already-redacted map; never put request bodies, tokens or
 * secrets in it.
 *
 * @param action    stable dotted action name, e.g. {@code entry.updated}
 * @param entityType short entity name, e.g. {@code entry}
 * @param entityId  public identifier (UUID or natural key); may be null
 * @param summary   short human-readable description without sensitive values
 * @param metadata  small redacted metadata map
 * @param actorUserId explicit actor for flows where no security context exists yet
 *                   (login); null means "resolve the current principal"
 * @param actorLabel optional actor override for events with no authenticated principal
 *                   (failed login); null means "resolve the current principal"
 */
public record ActivityEvent(
        String action,
        String entityType,
        String entityId,
        String summary,
        Map<String, Object> metadata,
        UUID actorUserId,
        String actorLabel) {

    public ActivityEvent {
        metadata = copyWithoutNulls(metadata);
    }

    public static ActivityEvent of(String action, String entityType, Object entityId,
                                   String summary, Map<String, Object> metadata) {
        return new ActivityEvent(action, entityType,
                entityId == null ? null : entityId.toString(), summary, metadata, null, null);
    }

    public static ActivityEvent of(String action, String entityType, Object entityId,
                                   String summary) {
        return of(action, entityType, entityId, summary, Map.of());
    }

    /** An event that must not resolve an authenticated principal (for example a failure). */
    public ActivityEvent withActorLabel(String label) {
        return new ActivityEvent(action, entityType, entityId, summary, metadata, actorUserId, label);
    }

    /** Binds the event to a known user when the security context is not populated yet. */
    public ActivityEvent forUser(UUID userId, String label) {
        return new ActivityEvent(action, entityType, entityId, summary, metadata, userId, label);
    }

    private static Map<String, Object> copyWithoutNulls(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (key != null && value != null) {
                copy.put(key, value);
            }
        });
        return Collections.unmodifiableMap(copy);
    }
}
