package com.cms.security.jwt;

import com.cms.security.SecurityProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-that-is-longer-than-32-bytes";
    private static final String OTHER_SECRET = "another-unit-test-secret-longer-than-32-bytes";

    private static JwtService service(String secret, String issuer, Duration accessTtl) {
        SecurityProperties properties = new SecurityProperties(
                new SecurityProperties.Jwt(secret, issuer, "forma-admin", accessTtl,
                        Duration.ofDays(14), Duration.ofSeconds(30), Duration.ofSeconds(10)),
                null, null, null, null, null);
        return new JwtService(new ObjectMapper(), properties);
    }

    @Test
    void issuedTokenRoundTripsItsClaims() {
        JwtService jwt = service(SECRET, "forma-cms", Duration.ofMinutes(10));
        UUID userId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();

        String token = jwt.issueAccessToken(userId, 7, familyId);
        JwtClaims claims = jwt.parse(token);

        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.tokenVersion()).isEqualTo(7);
        assertThat(claims.familyId()).isEqualTo(familyId);
        assertThat(claims.jwtId()).isNotBlank();
        assertThat(claims.expiresAt()).isAfter(claims.issuedAt());
    }

    @Test
    void tamperedSignatureIsRejected() {
        JwtService jwt = service(SECRET, "forma-cms", Duration.ofMinutes(10));
        String token = jwt.issueAccessToken(UUID.randomUUID(), 0, UUID.randomUUID());
        String tampered = token.substring(0, token.length() - 2) + "aa";

        assertThatThrownBy(() -> jwt.parse(tampered))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).getReason())
                .isEqualTo(JwtValidationException.Reason.SIGNATURE_INVALID);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String token = service(SECRET, "forma-cms", Duration.ofMinutes(10))
                .issueAccessToken(UUID.randomUUID(), 0, UUID.randomUUID());

        JwtService other = service(OTHER_SECRET, "forma-cms", Duration.ofMinutes(10));
        assertThatThrownBy(() -> other.parse(token))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).getReason())
                .isEqualTo(JwtValidationException.Reason.SIGNATURE_INVALID);
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService jwt = service(SECRET, "forma-cms", Duration.ofSeconds(-120));
        String token = jwt.issueAccessToken(UUID.randomUUID(), 0, UUID.randomUUID());

        assertThatThrownBy(() -> jwt.parse(token))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).getReason())
                .isEqualTo(JwtValidationException.Reason.EXPIRED);
    }

    @Test
    void wrongIssuerIsRejected() {
        String token = service(SECRET, "not-forma", Duration.ofMinutes(10))
                .issueAccessToken(UUID.randomUUID(), 0, UUID.randomUUID());

        JwtService jwt = service(SECRET, "forma-cms", Duration.ofMinutes(10));
        assertThatThrownBy(() -> jwt.parse(token))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).getReason())
                .isEqualTo(JwtValidationException.Reason.CLAIMS_INVALID);
    }

    @Test
    void malformedTokenIsRejected() {
        JwtService jwt = service(SECRET, "forma-cms", Duration.ofMinutes(10));
        assertThatThrownBy(() -> jwt.parse("not-a-token"))
                .isInstanceOf(JwtValidationException.class)
                .extracting(ex -> ((JwtValidationException) ex).getReason())
                .isEqualTo(JwtValidationException.Reason.MALFORMED);
    }

    @Test
    void shortSecretFailsAtStartup() {
        assertThatThrownBy(() -> service("too-short", "forma-cms", Duration.ofMinutes(10)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void missingSecretFailsAtStartup() {
        assertThatThrownBy(() -> service("  ", "forma-cms", Duration.ofMinutes(10)))
                .isInstanceOf(IllegalStateException.class);
    }
}
