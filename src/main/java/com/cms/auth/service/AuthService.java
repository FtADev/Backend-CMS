package com.cms.auth.service;

import com.cms.auth.domain.RevokedReason;
import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.util.Hashing;
import com.cms.security.SecurityProperties;
import com.cms.security.jwt.JwtService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.security.service.CmsUserDetailsService;
import com.cms.security.service.SecurityLogger;
import com.cms.user.dto.UserAccount;
import com.cms.user.service.UserAccountService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

/**
 * Credential verification and session creation. Failure responses are identical for an
 * unknown email, a wrong password and a disabled account; a dummy BCrypt comparison is
 * performed when the account does not exist so timing does not reveal it.
 */
@Service
public class AuthService {

    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid email or password.";

    private final UserAccountService userAccounts;
    private final CmsUserDetailsService userDetails;
    private final RefreshTokenService refreshTokens;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final LoginAttemptService loginAttempts;
    private final SecurityLogger securityLogger;
    private final SecurityProperties properties;
    private final Events events;
    private final String dummyHash;

    public AuthService(UserAccountService userAccounts,
                       CmsUserDetailsService userDetails,
                       RefreshTokenService refreshTokens,
                       JwtService jwtService,
                       PasswordEncoder passwordEncoder,
                       PasswordPolicy passwordPolicy,
                       LoginAttemptService loginAttempts,
                       SecurityLogger securityLogger,
                       SecurityProperties properties,
                       Events events) {
        this.userAccounts = userAccounts;
        this.userDetails = userDetails;
        this.refreshTokens = refreshTokens;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.loginAttempts = loginAttempts;
        this.securityLogger = securityLogger;
        this.properties = properties;
        this.events = events;
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing-equalisation");
    }

    public record LoginResult(UserAccount account, CurrentUser user, String accessToken, String refreshToken) {
    }

    public LoginResult login(String email, String password, String ipHash, String userAgentHash) {
        String normalized = UserAccountService.normalizeEmail(email);
        String emailHash = Hashing.sha256Hex(normalized == null ? "" : normalized);

        if (loginAttempts.isLocked(emailHash)) {
            securityLogger.lockout(emailHash);
            events.recordAs("anonymous", "auth.login.failed", "user", null,
                    "Login blocked by lockout", Map.of("reason", "locked"));
            throw new ApiException(ErrorCode.ACCOUNT_TEMPORARILY_LOCKED,
                    "Account is temporarily locked. Try again later.");
        }

        Optional<UserAccount> found = userAccounts.findByEmail(normalized);
        if (found.isEmpty()) {
            passwordEncoder.matches(password, dummyHash);
            loginAttempts.recordFailure(emailHash);
            securityLogger.loginFailed(emailHash, null, "unknown_user");
            events.recordAs("anonymous", "auth.login.failed", "user", null,
                    "Login failed", Map.of("reason", "unknown_user"));
            throw invalidCredentials();
        }

        UserAccount account = found.get();
        if (!account.active()) {
            loginAttempts.recordFailure(emailHash);
            securityLogger.loginFailed(emailHash, account.id(), "inactive");
            events.recordAs("anonymous", "auth.login.failed", "user", account.id(),
                    "Login failed", Map.of("reason", "inactive"));
            throw invalidCredentials();
        }

        if (!passwordEncoder.matches(password, account.passwordHash())) {
            loginAttempts.recordFailure(emailHash);
            securityLogger.loginFailed(emailHash, account.id(), "bad_password");
            events.recordAs("anonymous", "auth.login.failed", "user", account.id(),
                    "Login failed", Map.of("reason", "bad_password"));
            throw invalidCredentials();
        }

        loginAttempts.recordSuccess(emailHash);
        userAccounts.recordSuccessfulLogin(account.id());

        RefreshTokenService.IssuedRefreshToken refresh =
                refreshTokens.issueNewFamily(account.id(), ipHash, userAgentHash);
        String accessToken = jwtService.issueAccessToken(
                account.id(), account.tokenVersion(), refresh.familyId());

        CurrentUser principal = userDetails.loadById(account.id())
                .orElseThrow(() -> new IllegalStateException("User vanished during login: " + account.id()));
        securityLogger.loginSucceeded(account.id());
        events.recordForUser(account.id(), account.name(), "auth.login.succeeded",
                "user", account.id(), "Signed in");
        return new LoginResult(account, principal, accessToken, refresh.rawToken());
    }

    public record RefreshResult(CurrentUser user, String accessToken, String refreshToken) {
    }

    public RefreshResult refresh(String rawRefreshToken, String ipHash, String userAgentHash) {
        RefreshTokenService.RotatedRefreshToken rotated =
                refreshTokens.rotate(rawRefreshToken, ipHash, userAgentHash);
        String accessToken = jwtService.issueAccessToken(
                rotated.user().id(), rotated.user().tokenVersion(), rotated.familyId());
        CurrentUser principal = userDetails.loadById(rotated.user().id())
                .orElseThrow(() -> new IllegalStateException("User vanished during refresh: " + rotated.user().id()));
        return new RefreshResult(principal, accessToken, rotated.rawToken());
    }

    /**
     * Requires the current password, applies the password policy, then ends every session
     * and bumps the token version so outstanding access tokens stop working.
     */
    @Transactional
    public void changePassword(CurrentUser currentUser, String currentPassword, String newPassword) {
        UserAccount account = userAccounts.findById(currentUser.id())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Authentication is required."));

        if (!passwordEncoder.matches(currentPassword, account.passwordHash())) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Current password is incorrect.");
        }

        passwordPolicy.validate(newPassword, account.email(), "newPassword");
        userAccounts.changePassword(account.id(), passwordEncoder.encode(newPassword));
        refreshTokens.revokeAllSessions(account.id(), RevokedReason.PASSWORD_CHANGED);
        securityLogger.passwordChanged(account.id());
        events.record("auth.password_changed", "user", account.id(), "Password changed");
    }

    /** Ends the current session and records the logout after the token is revoked. */
    public void logout(String rawRefreshToken) {
        refreshTokens.logout(rawRefreshToken);
        events.recordAs("anonymous", "auth.logout", "user", null, "Signed out", Map.of());
    }

    public long accessTokenTtlSeconds() {
        return properties.jwt().accessTtl().toSeconds();
    }

    private static ApiException invalidCredentials() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS, INVALID_CREDENTIALS_MESSAGE);
    }
}
