package com.cms.auth.api;

import com.cms.auth.dto.AuthSessionResponse;
import com.cms.auth.dto.ChangePasswordRequest;
import com.cms.auth.dto.CsrfResponse;
import com.cms.auth.dto.CurrentUserResponse;
import com.cms.auth.dto.ForgotPasswordRequest;
import com.cms.auth.dto.LoginRequest;
import com.cms.auth.dto.PermissionMatrixResponse;
import com.cms.auth.dto.ResetPasswordRequest;
import com.cms.auth.service.AuthService;
import com.cms.auth.service.PasswordResetService;
import com.cms.auth.service.RefreshTokenService;
import com.cms.common.response.ApiResponse;
import com.cms.common.util.Hashing;
import com.cms.permission.service.PermissionCatalog;
import com.cms.security.SecurityProperties;
import com.cms.security.cookie.CookieFactory;
import com.cms.security.service.Authorities;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.user.mapper.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Authentication and self-service account endpoints. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenService refreshTokens;
    private final PasswordResetService passwordResets;
    private final CookieFactory cookieFactory;
    private final SecurityProperties properties;

    public AuthController(AuthService authService,
                          RefreshTokenService refreshTokens,
                          PasswordResetService passwordResets,
                          CookieFactory cookieFactory,
                          SecurityProperties properties) {
        this.authService = authService;
        this.refreshTokens = refreshTokens;
        this.passwordResets = passwordResets;
        this.cookieFactory = cookieFactory;
        this.properties = properties;
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate with email and password")
    public ApiResponse<AuthSessionResponse> login(@Valid @RequestBody LoginRequest request,
                                                  HttpServletRequest httpRequest,
                                                  HttpServletResponse httpResponse) {
        AuthService.LoginResult result = authService.login(
                request.email(), request.password(), hashIp(httpRequest), hashUserAgent(httpRequest));
        setSessionCookies(httpResponse, result.accessToken(), result.refreshToken());
        return ApiResponse.of(new AuthSessionResponse(UserMapper.toResponse(result.account())));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate the session tokens")
    public ResponseEntity<Void> refresh(@CookieValue(name = CookieFactory.REFRESH_COOKIE, required = false) String refreshToken,
                                        HttpServletRequest httpRequest,
                                        HttpServletResponse httpResponse) {
        AuthService.RefreshResult result = authService.refresh(
                refreshToken, hashIp(httpRequest), hashUserAgent(httpRequest));
        setSessionCookies(httpResponse, result.accessToken(), result.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke the current session")
    public ResponseEntity<Void> logout(@CookieValue(name = CookieFactory.REFRESH_COOKIE, required = false) String refreshToken,
                                       HttpServletResponse httpResponse) {
        refreshTokens.logout(refreshToken);
        clearSessionCookies(httpResponse);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @Operation(summary = "Current user and effective permissions")
    public ApiResponse<CurrentUserResponse> me(@AuthenticationPrincipal CurrentUser currentUser) {
        return ApiResponse.of(new CurrentUserResponse(
                currentUser.id(),
                currentUser.name(),
                currentUser.email(),
                new CurrentUserResponse.RoleRef(currentUser.roleCode(), currentUser.roleName()),
                groupByModule(currentUser.permissions())));
    }

    @GetMapping("/csrf")
    @Operation(summary = "Issue the CSRF cookie and return its header name")
    public ApiResponse<CsrfResponse> csrf(CsrfToken csrfToken) {
        return ApiResponse.of(new CsrfResponse(csrfToken.getToken(), csrfToken.getHeaderName()));
    }

    @GetMapping("/permissions")
    @Operation(summary = "Permission matrix (modules x actions)")
    public ApiResponse<PermissionMatrixResponse> permissions() {
        List<PermissionMatrixResponse.ModuleEntry> modules = PermissionCatalog.MODULES.stream()
                .map(module -> new PermissionMatrixResponse.ModuleEntry(
                        module.id(),
                        module.label(),
                        PermissionCatalog.ACTIONS.stream()
                                .map(action -> new PermissionMatrixResponse.ActionEntry(action.id(), action.label()))
                                .toList()))
                .toList();
        return ApiResponse.of(new PermissionMatrixResponse(modules));
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change the current user's password and end all sessions")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal CurrentUser currentUser,
                                               @Valid @RequestBody ChangePasswordRequest request,
                                               HttpServletResponse httpResponse) {
        authService.changePassword(currentUser, request.currentPassword(), request.newPassword());
        clearSessionCookies(httpResponse);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    @Operation(summary = "Request a password reset (always accepted)")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResets.requestReset(request.email());
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }

    @PostMapping("/reset-password")
    @Operation(summary = "Consume a reset token and set a new password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResets.resetPassword(request.token(), request.password());
        return ResponseEntity.noContent().build();
    }

    private void setSessionCookies(HttpServletResponse response, String accessToken, String refreshToken) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookieFactory.accessToken(accessToken, properties.jwt().accessTtl()).toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookieFactory.refreshToken(refreshToken, properties.jwt().refreshTtl()).toString());
    }

    private void clearSessionCookies(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookieFactory.clearAccessToken().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookieFactory.clearRefreshToken().toString());
    }

    private static Map<String, List<String>> groupByModule(Iterable<String> grantedKeys) {
        Map<String, TreeSet<String>> grouped = new LinkedHashMap<>();
        for (String key : Authorities.expand(toCollection(grantedKeys))) {
            String[] parts = key.split(":", 2);
            if (parts.length == 2) {
                grouped.computeIfAbsent(parts[0], ignored -> new TreeSet<>()).add(parts[1]);
            }
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        grouped.keySet().stream().sorted().forEach(module ->
                result.put(module, List.copyOf(grouped.get(module))));
        return result;
    }

    private static java.util.Collection<String> toCollection(Iterable<String> keys) {
        java.util.List<String> list = new java.util.ArrayList<>();
        keys.forEach(list::add);
        return list;
    }

    private static String hashIp(HttpServletRequest request) {
        return Hashing.sha256Hex("cms-ip:" + request.getRemoteAddr());
    }

    private static String hashUserAgent(HttpServletRequest request) {
        String userAgent = request.getHeader(HttpHeaders.USER_AGENT);
        return Hashing.sha256Hex("cms-ua:" + (userAgent == null ? "" : userAgent));
    }
}
