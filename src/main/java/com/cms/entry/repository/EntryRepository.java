package com.cms.entry.repository;

import com.cms.entry.domain.Entry;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EntryRepository extends JpaRepository<Entry, UUID> {

    /**
     * Serialises concurrent writes to one entry, so revision numbers and derived
     * relation/media rows are computed against a stable row.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Entry e where e.id = :id")
    Optional<Entry> findForUpdate(@Param("id") UUID id);

    @Query("select e.contentTypeId from Entry e where e.id = :id")
    Optional<UUID> findContentTypeIdById(@Param("id") UUID id);

    Optional<Entry> findFirstByTranslationGroupId(UUID translationGroupId);

    List<Entry> findByTranslationGroupIdOrderByLocaleAsc(UUID translationGroupId);

    boolean existsByTranslationGroupIdAndLocale(UUID translationGroupId, String locale);

    long countByContentTypeId(UUID contentTypeId);
}
