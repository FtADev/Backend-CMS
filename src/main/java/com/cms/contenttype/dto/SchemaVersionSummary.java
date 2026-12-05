package com.cms.contenttype.dto;

import java.time.Instant;

/** One row of the schema history. */
public record SchemaVersionSummary(int version, Instant createdAt) {
}
