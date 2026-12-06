package com.cms.entry.dto;

import java.util.UUID;

/** One outgoing relation, with enough target metadata for the admin UI. */
public record EntryRelationResponse(
        String fieldKey,
        int position,
        UUID targetEntryId,
        String targetType,
        String targetTitle,
        String targetLocale) {
}
