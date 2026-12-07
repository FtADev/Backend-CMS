package com.cms.common.event;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Convenience publisher for {@link ActivityEvent}. Publishing is synchronous and stays
 * inside the caller's transaction, so audit rows and durable webhook work are committed
 * or rolled back with the business change they describe.
 */
@Component
public class Events {

    private final ApplicationEventPublisher publisher;

    public Events(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    public void record(String action, String entityType, Object entityId, String summary) {
        record(action, entityType, entityId, summary, Map.of());
    }

    public void record(String action, String entityType, Object entityId, String summary,
                       Map<String, Object> metadata) {
        publisher.publishEvent(ActivityEvent.of(action, entityType, entityId, summary, metadata));
    }

    /** For events with no authenticated principal, such as a failed login. */
    public void recordAs(String actorLabel, String action, String entityType, Object entityId,
                         String summary, Map<String, Object> metadata) {
        publisher.publishEvent(
                ActivityEvent.of(action, entityType, entityId, summary, metadata)
                        .withActorLabel(actorLabel));
    }

    /** For flows that know the user before the security context is populated (login). */
    public void recordForUser(UUID userId, String label, String action, String entityType,
                              Object entityId, String summary) {
        publisher.publishEvent(
                ActivityEvent.of(action, entityType, entityId, summary, Map.of())
                        .forUser(userId, label));
    }
}
