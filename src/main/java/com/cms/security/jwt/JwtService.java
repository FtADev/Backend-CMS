package com.cms.security.jwt;

import com.cms.security.SecurityProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * HS256 access tokens. Claims are deliberately minimal: {@code sub}, {@code tv},
 * {@code fam}, {@code jti}, {@code iat}, {@code exp}, {@code iss}, {@code aud}. No email,
 * role or permission is embedded, so authorization data is re-read per request.
 */
@Service
public class JwtService {

    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final ObjectMapper objectMapper;
    private final SecurityProperties.Jwt properties;
    private final byte[] secret;

    public JwtService(ObjectMapper objectMapper, SecurityProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties.jwt();
        if (this.properties.secret() == null || this.properties.secret().isBlank()) {
            throw new IllegalStateException("cms.security.jwt.secret (CMS_JWT_SECRET) is required");
        }
        this.secret = this.properties.secret().getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < 32) {
            throw new IllegalStateException("cms.security.jwt.secret must be at least 32 bytes");
        }
    }

    public String issueAccessToken(UUID userId, int tokenVersion, UUID familyId) {
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(properties.accessTtl());
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("sub", userId.toString());
        payload.put("tv", tokenVersion);
        payload.put("fam", familyId.toString());
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("iat", issuedAt.getEpochSecond());
        payload.put("exp", expiresAt.getEpochSecond());
        payload.put("iss", properties.issuer());
        payload.put("aud", properties.audience());
        return encode(payload);
    }

    public JwtClaims parse(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new JwtValidationException(JwtValidationException.Reason.MALFORMED, "Token is not a JWS");
        }
        verifySignature(parts);

        JsonNode payload;
        try {
            payload = objectMapper.readTree(BASE64_URL_DECODER.decode(parts[1]));
        } catch (Exception ex) {
            throw new JwtValidationException(JwtValidationException.Reason.MALFORMED, "Token payload is unreadable", ex);
        }

        if (!properties.issuer().equals(text(payload, "iss"))
                || !properties.audience().equals(text(payload, "aud"))) {
            throw new JwtValidationException(JwtValidationException.Reason.CLAIMS_INVALID, "Issuer or audience mismatch");
        }

        Instant expiresAt = Instant.ofEpochSecond(longClaim(payload, "exp"));
        Instant issuedAt = Instant.ofEpochSecond(longClaim(payload, "iat"));
        if (expiresAt.plus(properties.clockSkew()).isBefore(Instant.now())) {
            throw new JwtValidationException(JwtValidationException.Reason.EXPIRED, "Token has expired");
        }

        try {
            return new JwtClaims(
                    UUID.fromString(text(payload, "sub")),
                    payload.get("tv").asInt(),
                    UUID.fromString(text(payload, "fam")),
                    text(payload, "jti"),
                    issuedAt,
                    expiresAt);
        } catch (RuntimeException ex) {
            throw new JwtValidationException(JwtValidationException.Reason.CLAIMS_INVALID, "Token claims are invalid", ex);
        }
    }

    private String encode(ObjectNode payload) {
        String header = BASE64_URL.encodeToString(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String body;
        try {
            body = BASE64_URL.encodeToString(objectMapper.writeValueAsBytes(payload));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize token payload", ex);
        }
        String signingInput = header + "." + body;
        return signingInput + "." + BASE64_URL.encodeToString(sign(signingInput));
    }

    private void verifySignature(String[] parts) {
        byte[] expected = sign(parts[0] + "." + parts[1]);
        byte[] actual;
        try {
            actual = BASE64_URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new JwtValidationException(JwtValidationException.Reason.MALFORMED, "Signature is not valid base64url", ex);
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new JwtValidationException(JwtValidationException.Reason.SIGNATURE_INVALID, "Signature does not match");
        }
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to sign token", ex);
        }
    }

    private static String text(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isTextual()) {
            throw new JwtValidationException(JwtValidationException.Reason.CLAIMS_INVALID, "Missing claim " + field);
        }
        return value.asText();
    }

    private static long longClaim(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isNumber()) {
            throw new JwtValidationException(JwtValidationException.Reason.CLAIMS_INVALID, "Missing claim " + field);
        }
        return value.asLong();
    }
}
