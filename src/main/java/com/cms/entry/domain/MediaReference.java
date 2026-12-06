package com.cms.entry.domain;

import java.util.UUID;

/** One media id referenced by entry data. Asset existence is validated in Phase 6. */
public record MediaReference(String fieldKey, UUID assetId, int itemIndex) {
}
