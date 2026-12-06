package com.cms.media.service;

import com.cms.media.domain.MediaKind;
import com.cms.media.repository.MediaAssetRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class MediaReferenceGuard implements MediaReferencePort {

    private final MediaLockService locks;
    private final MediaAssetRepository assets;

    public MediaReferenceGuard(MediaLockService locks, MediaAssetRepository assets) {
        this.locks = locks;
        this.assets = assets;
    }

    @Override
    public List<AssetReference> lockAndFindMissing(Collection<AssetReference> references) {
        return lockAndValidate(references).stream()
                .map(InvalidReference::reference)
                .toList();
    }

    @Override
    public List<InvalidReference> lockAndValidate(Collection<AssetReference> references) {
        if (references == null || references.isEmpty()) {
            return List.of();
        }
        Set<UUID> ids = new HashSet<>();
        references.forEach(reference -> ids.add(reference.assetId()));
        locks.lockAll(ids);

        Map<UUID, MediaKind> active = new HashMap<>();
        for (Object[] row : assets.findActiveKinds(ids)) {
            active.put((UUID) row[0], (MediaKind) row[1]);
        }

        List<InvalidReference> invalid = new ArrayList<>();
        for (AssetReference reference : references) {
            MediaKind kind = active.get(reference.assetId());
            if (kind == null) {
                invalid.add(new InvalidReference(reference, "MEDIA_ASSET_NOT_FOUND"));
            } else if (reference.allowedKinds() != null && !reference.allowedKinds().isEmpty()
                    && reference.allowedKinds().stream()
                    .noneMatch(allowed -> MediaKind.fromWire(allowed)
                            .map(mediaKind -> mediaKind == kind).orElse(false))) {
                invalid.add(new InvalidReference(reference, "MEDIA_TYPE_NOT_ALLOWED"));
            }
        }
        return invalid;
    }
}
