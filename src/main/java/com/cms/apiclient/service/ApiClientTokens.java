package com.cms.apiclient.service;

import com.cms.common.util.Hashing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Token format {@code fca_<publicId(12)>_<secret(43)>}. The secret is 32 random bytes in
 * Base64URL without padding (43 characters). Only its SHA-256 is stored; lookups use the
 * public id and the hash comparison is constant time.
 */
public final class ApiClientTokens {

    public static final String PREFIX = "fca_";
    public static final int PUBLIC_ID_LENGTH = 12;
    public static final int SECRET_LENGTH = 43;
    private static final int MAX_TOKEN_LENGTH = 128;
    private static final String ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final Pattern TOKEN = Pattern.compile(
            "^fca_([A-Za-z0-9]{12})_([A-Za-z0-9_-]{43})$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private ApiClientTokens() {
    }

    public record Issued(String publicId, String secret, String rawToken, String tokenPrefix,
                         String secretHash) {
    }

    public static Issued issue() {
        String publicId = randomPublicId();
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String rawToken = PREFIX + publicId + "_" + secret;
        return new Issued(publicId, secret, rawToken, displayPrefix(publicId),
                hashSecret(secret));
    }

    /** Re-issues only the secret for an existing client, keeping the public id stable. */
    public static Issued rotate(String publicId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new Issued(publicId, secret, PREFIX + publicId + "_" + secret,
                displayPrefix(publicId), hashSecret(secret));
    }

    public static String randomPublicId() {
        StringBuilder builder = new StringBuilder(PUBLIC_ID_LENGTH);
        for (int i = 0; i < PUBLIC_ID_LENGTH; i++) {
            builder.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return builder.toString();
    }

    public static String displayPrefix(String publicId) {
        return PREFIX + publicId + "_…";
    }

    public static String hashSecret(String secret) {
        return Hashing.sha256Hex(secret);
    }

    /** @return the public id when the token is well-formed; never the secret */
    public static Optional<String> parsePublicId(String rawToken) {
        if (rawToken == null || rawToken.length() > MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        Matcher matcher = TOKEN.matcher(rawToken);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(matcher.group(1));
    }

    public static boolean matches(String rawToken, String storedHash) {
        if (rawToken == null || storedHash == null) {
            return false;
        }
        Matcher matcher = TOKEN.matcher(rawToken);
        if (!matcher.matches()) {
            return false;
        }
        byte[] computed = hashSecret(matcher.group(2)).getBytes(StandardCharsets.UTF_8);
        byte[] stored = storedHash.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(computed, stored);
    }

    public static boolean isBearer(String header) {
        return header != null && header.regionMatches(true, 0, "Bearer ", 0, 7);
    }

    public static Optional<String> bearerToken(String header) {
        if (!isBearer(header)) {
            return Optional.empty();
        }
        String token = header.substring(7).trim();
        return token.isEmpty() || token.length() > MAX_TOKEN_LENGTH
                ? Optional.empty() : Optional.of(token);
    }
}
