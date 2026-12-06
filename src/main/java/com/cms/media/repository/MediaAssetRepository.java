package com.cms.media.repository;

import com.cms.media.domain.MediaAsset;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaAssetRepository
        extends JpaRepository<MediaAsset, UUID>, JpaSpecificationExecutor<MediaAsset> {

    Optional<MediaAsset> findByIdAndDeletedAtIsNull(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MediaAsset m where m.id = :id and m.deletedAt is null")
    Optional<MediaAsset> findActiveForUpdate(@Param("id") UUID id);

    boolean existsByRelativePathAndDeletedAtIsNull(String relativePath);

    @Query("select m.id from MediaAsset m where m.id in :ids and m.deletedAt is null")
    List<UUID> findActiveIds(@Param("ids") Collection<UUID> ids);

    @Query("select m.id, m.mediaType from MediaAsset m where m.id in :ids and m.deletedAt is null")
    List<Object[]> findActiveKinds(@Param("ids") Collection<UUID> ids);
}
