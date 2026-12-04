package com.cms.auth.service;

import com.cms.auth.domain.RefreshToken;
import com.cms.auth.domain.RevokedReason;
import com.cms.auth.repository.RefreshTokenRepository;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.util.Hashing;
import com.cms.security.SecurityProperties;
import com.cms.security.service.SecurityLogger;
import com.cms.user.dto.UserAccount;
import com.cms.user.service.UserAccountService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Refresh-token rotation per SECURITY.md §7. The raw token exists only in the cookie;
 * only its SHA-256 hash is persisted. A row lock serializes concurrent refreshes; a
 * replay inside the grace window is a benign double-submit, outside it the whole family
 * is revoked.
 */
@Service
public class RefreshTokenService {

    private final RefreshTokenRepository repository;
    private final UserAccountService userAccounts;
    private final SecurityLogger securityLogger;
    private final SecurityProperties.Jwt properties;

    public RefreshTokenService(RefreshTokenRepository repository,
                               UserAccountService userAccounts,
                               SecurityLogger securityLogger,
                               SecurityProperties properties) {
        this.repository = repository;
        this.userAccounts = userAccounts;
        this.securityLogger = securityLogger;
        this.properties = properties.jwt();
    }

    public record IssuedRefreshToken(String rawToken, UUID familyId, Instant expiresAt) {
    }

    public record RotatedRefreshToken(UserAccount user, String rawToken, UUID familyId) {
    }

    @Transactional
    public IssuedRefreshToken issueNewFamily(UUID userId, String ipHash, String userAgentHash) {
        Instant now = Instant.now();
        UUID familyId = UUID.randomUUID();
        String rawToken = Hashing.newRefreshToken();
        Instant expiresAt = now.plus(properties.refreshTtl());
        repository.save(new RefreshToken(
                UUID.randomUUID(), userId, familyId, Hashing.sha256Hex(rawToken),
                null, now, expiresAt, ipHash, userAgentHash));
        return new IssuedRefreshToken(rawToken, familyId, expiresAt);
    }

    /**
     * Rotates a presented refresh token.
     *
     * <p>{@code noRollbackFor} is deliberate: every {@link ApiException} in this method is
     * thrown only after the writes that must survive (family revocation on reuse or a
     * disabled account). Revoking in a nested transaction would deadlock against the
     * {@code SELECT … FOR UPDATE} this transaction already holds on the token row.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public RotatedRefreshToken rotate(String rawToken, String ipHash, String userAgentHash) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token is missing.");
        }

        RefreshToken current = repository.findByTokenHashForUpdate(Hashing.sha256Hex(rawToken))
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token is invalid."));

        Instant now = Instant.now();

        if (current.getRevokedAt() != null) {
            boolean benignDoubleSubmit = current.getRevokedReason() == RevokedReason.ROTATED
                    && now.isBefore(current.getRevokedAt().plus(properties.refreshGrace()));
            if (benignDoubleSubmit) {
                securityLogger.refreshRejected(current.getUserId(), "ALREADY_ROTATED");
                throw new ApiException(ErrorCode.TOKEN_ALREADY_ROTATED,
                        "This session was already refreshed by another request.");
            }
            repository.revokeFamily(current.getFamilyId(), now, RevokedReason.REUSE_DETECTED);
            securityLogger.refreshReuseDetected(current.getUserId(), current.getFamilyId());
            throw new ApiException(ErrorCode.REFRESH_TOKEN_REUSED,
                    "Refresh token reuse detected; the session has been revoked.");
        }

        if (current.getExpiresAt().isBefore(now)) {
            throw new ApiException(ErrorCode.REFRESH_TOKEN_EXPIRED, "Refresh token has expired.");
        }

        UserAccount user = userAccounts.findById(current.getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token is invalid."));

        if (!user.active()) {
            repository.revokeFamily(current.getFamilyId(), now, RevokedReason.ACCOUNT_DISABLED);
            throw new ApiException(ErrorCode.ACCOUNT_DISABLED, "This account is disabled.");
        }

        String newRawToken = Hashing.newRefreshToken();
        UUID newId = UUID.randomUUID();
        repository.save(new RefreshToken(
                newId, user.id(), current.getFamilyId(), Hashing.sha256Hex(newRawToken),
                current.getId(), now, current.getExpiresAt(), ipHash, userAgentHash));
        current.rotateTo(newId, now);

        securityLogger.refreshSucceeded(user.id(), current.getFamilyId());
        return new RotatedRefreshToken(user, newRawToken, current.getFamilyId());
    }

    /** Revokes the family of the presented token. Unknown, expired or already revoked tokens are a no-op. */
    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        repository.findByTokenHash(Hashing.sha256Hex(rawToken)).ifPresent(token -> {
            repository.revokeFamily(token.getFamilyId(), Instant.now(), RevokedReason.LOGOUT);
            securityLogger.loggedOut(token.getUserId(), token.getFamilyId());
        });
    }

    /** Used by password change/reset: every session of the user ends. */
    @Transactional
    public void revokeAllSessions(UUID userId, RevokedReason reason) {
        repository.revokeAllForUser(userId, Instant.now(), reason);
    }
}
