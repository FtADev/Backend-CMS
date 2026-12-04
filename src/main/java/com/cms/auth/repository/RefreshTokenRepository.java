package com.cms.auth.repository;

import com.cms.auth.domain.RefreshToken;
import com.cms.auth.domain.RevokedReason;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("hash") String hash);

    Optional<RefreshToken> findByTokenHash(String hash);

    @Modifying
    @Query("""
            update RefreshToken t
               set t.revokedAt = :at, t.revokedReason = :reason
             where t.familyId = :familyId and t.revokedAt is null
            """)
    int revokeFamily(@Param("familyId") UUID familyId,
                     @Param("at") Instant at,
                     @Param("reason") RevokedReason reason);

    @Modifying
    @Query("""
            update RefreshToken t
               set t.revokedAt = :at, t.revokedReason = :reason
             where t.userId = :userId and t.revokedAt is null
            """)
    int revokeAllForUser(@Param("userId") UUID userId,
                         @Param("at") Instant at,
                         @Param("reason") RevokedReason reason);

    long countByFamilyIdAndRevokedAtIsNull(UUID familyId);
}
