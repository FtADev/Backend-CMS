package com.cms.entry.dto;

import java.time.Instant;
import java.util.UUID;

public record EntryRevisionSummary(
        int version,
        int schemaVersion,
        String status,
        UUID createdBy,
        Instant createdAt,
        String note) {
}
