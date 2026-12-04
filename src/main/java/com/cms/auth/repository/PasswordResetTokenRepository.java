package com.cms.auth.repository;

import com.cms.auth.domain.PasswordResetToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

    /**
     * Locks the row for the duration of the reset transaction. Two concurrent submissions
     * of the same token are therefore serialized: the loser blocks until the winner
     * commits, then observes {@code used_at} and is rejected.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PasswordResetToken t where t.tokenHash = :tokenHash")
    Optional<PasswordResetToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("""
            update PasswordResetToken t
               set t.usedAt = :at
             where t.userId = :userId and t.usedAt is null
            """)
    int invalidateOpenTokens(@Param("userId") UUID userId, @Param("at") Instant at);
}
