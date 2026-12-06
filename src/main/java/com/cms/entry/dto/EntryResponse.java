package com.cms.entry.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/** Admin entry document: the frontend Entry shape plus server metadata. */
public record EntryResponse(
        UUID id,
        String type,
        String title,
        String status,
        UUID authorId,
        String locale,
        Instant createdAt,
        Instant updatedAt,
        JsonNode data,
        String slug,
        UUID translationGroupId,
        long version,
        Instant publishedAt,
        Instant scheduledAt,
        Integer publishedRevision,
        boolean hasUnpublishedChanges) {
}
