package com.cms.entry.dto;

import java.util.UUID;

/** One entry that references the requested entry through a Relation field. */
public record EntryReferenceResponse(
        UUID entryId,
        String type,
        String title,
        String locale,
        String fieldKey,
        int position) {
}
