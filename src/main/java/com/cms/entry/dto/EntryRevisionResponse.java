package com.cms.entry.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record EntryRevisionResponse(
        int version,
        int schemaVersion,
        String status,
        JsonNode data,
        UUID createdBy,
        Instant createdAt,
        String note) {
}
