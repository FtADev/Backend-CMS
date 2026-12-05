package com.cms.contenttype.repository;

import com.cms.contenttype.domain.ContentTypeVersion;
import com.cms.contenttype.dto.SchemaVersionSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContentTypeVersionRepository extends JpaRepository<ContentTypeVersion, UUID> {

    @Query("""
            select new com.cms.contenttype.dto.SchemaVersionSummary(v.version, v.createdAt)
              from ContentTypeVersion v
             where v.contentTypeId = :contentTypeId
             order by v.version desc
            """)
    List<SchemaVersionSummary> findSummaries(@Param("contentTypeId") UUID contentTypeId);

    Optional<ContentTypeVersion> findByContentTypeIdAndVersion(UUID contentTypeId, int version);

    long countByContentTypeId(UUID contentTypeId);
}
