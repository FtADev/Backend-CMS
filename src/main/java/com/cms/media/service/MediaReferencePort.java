package com.cms.media.service;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Narrow boundary implemented by the media module and used by entry writes. It locks
 * referenced assets in a deterministic order and reports missing or soft-deleted ids.
 */
public interface MediaReferencePort {

    record AssetReference(UUID assetId, String fieldKey, String jsonPath, List<String> allowedKinds) {

        public AssetReference(UUID assetId, String fieldKey, String jsonPath) {
            this(assetId, fieldKey, jsonPath, List.of());
        }
    }

    record InvalidReference(AssetReference reference, String errorCode) {
    }

    List<AssetReference> lockAndFindMissing(Collection<AssetReference> references);

    /** Locks assets and reports missing/deleted ids and media-kind violations. */
    List<InvalidReference> lockAndValidate(Collection<AssetReference> references);
}
