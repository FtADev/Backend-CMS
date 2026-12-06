package com.cms.media.service;

import java.util.List;
import java.util.UUID;

/**
 * Implemented by the entry module (which owns entry_media_refs). Media deletion consults
 * it while holding the asset advisory lock.
 */
public interface MediaUsagePort {

    record MediaUsage(UUID entryId, String typeUid, String title, String locale,
                      String status, boolean published, String fieldKey, String jsonPath) {
    }

    List<MediaUsage> findUsages(UUID assetId);

    /** Removes the asset from draft JSON and derived rows; published revisions are untouched. */
    int removeDraftReferences(UUID assetId);
}
