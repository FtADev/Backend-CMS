package com.cms.apiclient.dto;

import java.time.Instant;
import java.util.List;

/** Absent fields are unchanged. {@code status} accepts Active or Inactive only. */
public record UpdateApiClientRequest(
        String name,
        String description,
        List<String> scopes,
        String status,
        Instant expiresAt) {
}
