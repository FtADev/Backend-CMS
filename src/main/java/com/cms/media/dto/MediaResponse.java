package com.cms.media.dto;

import java.time.Instant;
import java.util.UUID;

/** Public admin media contract; `type` and `visibility` use the frontend wire strings. */
public record MediaResponse(
        UUID id,
        String name,
        String originalFilename,
        String type,
        long sizeBytes,
        String mimeType,
        String alt,
        String caption,
        String description,
        String visibility,
        String url,
        Integer width,
        Integer height,
        Instant createdAt,
        Instant updatedAt) {
}
