package com.cms.publishing.dto;

import java.time.Instant;
import java.util.UUID;

/** Safe operational projection of an entry; never contains working or published JSON data. */
public record PublishingEntryView(
        UUID id,
        String type,
        String title,
        String status,
        String locale,
        UUID authorId,
        Instant createdAt,
        Instant updatedAt,
        Instant publishedAt,
        Instant scheduledAt,
        Integer publishedRevision,
        String reviewReason,
        long version) {
}
