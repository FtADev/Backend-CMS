package com.cms.contenttype.dto;

import com.cms.contenttype.domain.ContentTypeKind;

import java.util.List;
import java.util.UUID;

/** Immutable content-type definition used by entry validation and title/slug derivation. */
public record EntrySchemaSpec(
        UUID id,
        String uid,
        ContentTypeKind kind,
        int version,
        String titleField,
        List<EntryFieldSpec> fields) {

    public EntrySchemaSpec {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }
}
