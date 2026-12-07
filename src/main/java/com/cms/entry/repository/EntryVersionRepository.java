package com.cms.entry.repository;

import com.cms.entry.domain.EntryVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EntryVersionRepository extends JpaRepository<EntryVersion, UUID> {

    @Query("select coalesce(max(v.version), 0) from EntryVersion v where v.entryId = :entryId")
    int maxVersion(@Param("entryId") UUID entryId);

    List<EntryVersion> findByEntryIdOrderByVersionDesc(UUID entryId);

    Optional<EntryVersion> findByEntryIdAndVersion(UUID entryId, int version);

    /**
     * Draft retention never removes a publication snapshot: published rows are
     * retained for as long as the entry exists, independent of the last-50 window.
     */
    @Modifying
    @Query("delete from EntryVersion v where v.entryId = :entryId "
            + "and v.version <= :cutoff and v.published = false")
    int prune(@Param("entryId") UUID entryId, @Param("cutoff") int cutoff);
}
