package com.cms.contenttype.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** A stored schema snapshot. `snapshot` is the full API document at that version. */
public record SchemaVersionResponse(int version, JsonNode snapshot, Instant createdAt) {
}
