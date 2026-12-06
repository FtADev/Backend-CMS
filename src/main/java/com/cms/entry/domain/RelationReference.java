package com.cms.entry.domain;

import java.util.UUID;

/** One validated relation target, derived from an entry's Relation field value. */
public record RelationReference(String fieldKey, UUID targetEntryId, int position,
                                String targetTypeUid) {
}
