package com.cms.contenttype.dto;

import java.time.Instant;
import java.util.List;

/**
 * The frontend `Schema` document, one-to-one: `id` is the schema uid, `api` is the api
 * id and `kind` is the frontend string (`Collection Type`, `Single Type`, `Component`).
 * The only additive property is `publicRead` on fields (public delivery allowlist).
 */
public record ContentTypeResponse(
        String id,
        String name,
        String api,
        String kind,
        String icon,
        String description,
        int version,
        String titleField,
        List<FieldResponse> fields,
        Instant createdAt,
        Instant updatedAt) {
}
