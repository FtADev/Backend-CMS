package com.cms.contenttype.repository;

import com.cms.contenttype.domain.ContentType;
import com.cms.contenttype.domain.ContentTypeKind;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContentTypeRepository extends JpaRepository<ContentType, UUID> {

    @EntityGraph(attributePaths = "fields")
    Optional<ContentType> findByUid(String uid);

    /** Row lock that serialises concurrent schema writes; fields load lazily in-transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ContentType t where t.uid = :uid")
    Optional<ContentType> findForUpdate(@Param("uid") String uid);

    boolean existsByUid(String uid);

    boolean existsByApiId(String apiId);

    boolean existsByApiIdAndIdNot(String apiId, UUID id);

    @EntityGraph(attributePaths = "fields")
    @Query("select distinct t from ContentType t where t.kind in :kinds")
    List<ContentType> findAllWithFieldsByKindIn(@Param("kinds") Collection<ContentTypeKind> kinds);

    @Query("select t.uid from ContentType t where t.kind = :kind")
    List<String> findUidsByKind(@Param("kind") ContentTypeKind kind);

    @Query("select t.uid from ContentType t where t.kind in :kinds")
    List<String> findUidsByKindIn(@Param("kinds") Collection<ContentTypeKind> kinds);
}
