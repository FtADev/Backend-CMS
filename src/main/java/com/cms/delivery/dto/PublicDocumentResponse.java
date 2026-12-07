package com.cms.delivery.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record PublicDocumentResponse(
        UUID id,
        String type,
        String slug,
        String locale,
        Instant publishedAt,
        JsonNode data) {
}
