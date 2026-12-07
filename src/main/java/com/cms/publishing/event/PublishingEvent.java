package com.cms.publishing.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Transaction-aware lifecycle event. Phase 7 only logs it after commit; Phase 8's
 * activity-log and webhook listeners can consume the same event without changing the
 * publishing service. The event never carries entry JSON.
 */
public record PublishingEvent(
        String type,
        UUID entryId,
        String contentType,
        String slug,
        String locale,
        String status,
        String reason,
        UUID actorId,
        Instant occurredAt) {

    public static final String SUBMITTED = "content.submitted";
    public static final String APPROVED = "content.approved";
    public static final String REJECTED = "content.rejected";
    public static final String PUBLISHED = "content.published";
    public static final String UNPUBLISHED = "content.unpublished";
    public static final String ARCHIVED = "content.archived";
    public static final String SCHEDULED = "content.scheduled";
    public static final String SCHEDULE_CANCELLED = "content.schedule_cancelled";
    public static final String SCHEDULE_CHANGED = "content.schedule_changed";
}
