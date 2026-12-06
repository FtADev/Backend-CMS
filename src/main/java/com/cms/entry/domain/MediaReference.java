package com.cms.entry.domain;

import java.util.List;
import java.util.UUID;

/**
 * One media id referenced by entry data. The JSON pointer supports precise cleanup;
 * the allowed kinds are the field's configured media restrictions.
 */
public record MediaReference(String fieldKey, UUID assetId, int itemIndex, String jsonPath,
                             List<String> allowedKinds) {

    public MediaReference(String fieldKey, UUID assetId, int itemIndex, String jsonPath) {
        this(fieldKey, assetId, itemIndex, jsonPath, List.of());
    }
}
