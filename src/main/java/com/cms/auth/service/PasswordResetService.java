package com.cms.auth.service;

import com.cms.auth.domain.PasswordResetToken;
import com.cms.auth.domain.RevokedReason;
import com.cms.auth.repository.PasswordResetTokenRepository;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.exception.NotFoundException;
import com.cms.common.util.Hashing;
import com.cms.security.SecurityProperties;
import com.cms.security.ratelimit.RateLimiter;
import com.cms.security.service.SecurityLogger;
import com.cms.user.dto.UserAccount;
import com.cms.user.service.UserAccountService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Password reset. {@code requestReset} never reveals whether an account exists; the
 * token is single-use, stored as a SHA-256 hash, and expires after the configured TTL.
 */
@Service
public class PasswordResetService {

    private static final int PER_EMAIL_LIMIT = 3;
    private static final Duration PER_EMAIL_WINDOW = Duration.ofMinutes(60);

    private final UserAccountService userAccounts;
    private final RefreshTokenService refreshTokens;
    private final PasswordResetTokenRepository tokens;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final ApplicationEventPublisher events;
    private final SecurityLogger securityLogger;
    private final com.cms.common.event.Events audit;
    private final SecurityProperties.Reset properties;

    public PasswordResetService(UserAccountService userAccounts,
                                RefreshTokenService refreshTokens,
                                PasswordResetTokenRepository tokens,
                                PasswordPolicy passwordPolicy,
                                PasswordEncoder passwordEncoder,
                                RateLimiter rateLimiter,
                                ApplicationEventPublisher events,
                                SecurityLogger securityLogger,
                                com.cms.common.event.Events audit,
                                SecurityProperties properties) {
        this.userAccounts = userAccounts;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.events = events;
        this.securityLogger = securityLogger;
        this.audit = audit;
        this.properties = properties.reset();
    }

    public record IssuedResetToken(String rawToken, Instant expiresAt) {
    }

    /** Always succeeds from the caller's point of view. */
    @Transactional
    public void requestReset(String email) {
        String normalized = UserAccountService.normalizeEmail(email);
        if (!rateLimiter.tryAcquire("forgot-email", Hashing.sha256Hex(normalized), PER_EMAIL_LIMIT, PER_EMAIL_WINDOW)) {
            securityLogger.passwordResetRequested(null);
            return;
        }
        userAccounts.findByEmail(normalized).ifPresent(user -> issue(user.id(), user.email()));
    }

    /**
     * Issues a reset/activation token for a known account, used by administrators. Unlike
     * {@link #requestReset(String)} it is not rate-limited (the caller is authenticated
     * and permission-gated) and it reports whether the account exists.
     */
    @Transactional
    public IssuedResetToken issueForUser(UUID userId) {
        UserAccount user = userAccounts.findById(userId)
                .orElseThrow(() -> NotFoundException.of("User", userId));
        return issue(user.id(), user.email());
    }

    private IssuedResetToken issue(UUID userId, String email) {
        Instant now = Instant.now();
        tokens.invalidateOpenTokens(userId, now);
        String rawToken = Hashing.newResetToken();
        Instant expiresAt = now.plus(properties.tokenTtl());
        tokens.save(new PasswordResetToken(UUID.randomUUID(), userId, Hashing.sha256Hex(rawToken), expiresAt));
        securityLogger.passwordResetRequested(userId);
        events.publishEvent(new PasswordResetRequestedEvent(userId, email, rawToken, expiresAt));
        return new IssuedResetToken(rawToken, expiresAt);
    }

    /**
     * Consumes the reset token and replaces the password. The row lock, the password
     * update, the token consumption and the revocation of every refresh-token family all
     * run in this one transaction ({@link RefreshTokenService#revokeAllSessions} joins it),
     * so a reset either ends every session or changes nothing.
     */
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        PasswordResetToken token = tokens.findByTokenHashForUpdate(Hashing.sha256Hex(rawToken))
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_RESET_TOKEN, "Reset token is invalid."));

        if (token.getUsedAt() != null) {
            throw new ApiException(ErrorCode.INVALID_RESET_TOKEN, "Reset token has already been used.");
        }
        if (token.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(ErrorCode.RESET_TOKEN_EXPIRED, "Reset token has expired.");
        }

        UserAccount user = userAccounts.findById(token.getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_RESET_TOKEN, "Reset token is invalid."));

        passwordPolicy.validate(newPassword, user.email(), "password");
        String newHash = passwordEncoder.encode(newPassword);
        token.markUsed(Instant.now());

        userAccounts.changePassword(user.id(), newHash);
        // A reset is a credential change: every session that existed before it ends.
        refreshTokens.revokeAllSessions(user.id(), RevokedReason.PASSWORD_CHANGED);
        tokens.invalidateOpenTokens(user.id(), Instant.now());
        securityLogger.passwordResetCompleted(user.id());
        audit.record("auth.password_reset", "user", user.id(), "Password reset completed");
    }
}
