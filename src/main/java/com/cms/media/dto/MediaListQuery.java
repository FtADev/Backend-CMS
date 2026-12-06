package com.cms.media.dto;

import java.time.Instant;

public record MediaListQuery(
        String search,
        String type,
        String visibility,
        Instant createdFrom,
        Instant createdTo,
        int page,
        int size,
        String sort) {
}
