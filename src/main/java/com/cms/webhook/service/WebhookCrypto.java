package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM for webhook signing secrets. Layout on disk: {@code iv(12) || ciphertext ||
 * tag(16)}. A fresh random IV is used for every encryption. The key comes only from
 * {@code CMS_WEBHOOK_ENC_KEY} (base64, exactly 32 bytes); production startup fails without
 * it. Secrets are never logged or returned after the create/rotate response.
 */
@Component
public class WebhookCrypto {

    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final boolean configured;

    public WebhookCrypto(WebhookProperties properties, Environment environment) {
        boolean production = environment.acceptsProfiles(Profiles.of("prod"));
        if (production && properties.trustAllTls()) {
            throw new IllegalStateException(
                    "cms.webhooks.trust-all-tls must never be enabled in production.");
        }
        if (production && properties.allowPrivateTargets()) {
            throw new IllegalStateException(
                    "cms.webhooks.allow-private-targets must never be enabled in production.");
        }
        if (!StringUtils.hasText(properties.encryptionKey())) {
            if (production) {
                throw new IllegalStateException(
                        "CMS_WEBHOOK_ENC_KEY is required in production (base64, 32 bytes).");
            }
            this.key = null;
            this.configured = false;
            return;
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(properties.encryptionKey().trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("CMS_WEBHOOK_ENC_KEY is not valid base64.", ex);
        }
        if (decoded.length != 32) {
            throw new IllegalStateException(
                    "CMS_WEBHOOK_ENC_KEY must decode to exactly 32 bytes.");
        }
        this.key = new SecretKeySpec(decoded, "AES");
        this.configured = true;
    }

    public boolean configured() {
        return configured;
    }

    public void requireConfigured() {
        if (!configured) {
            throw new IllegalStateException(
                    "Webhook encryption is not configured; set CMS_WEBHOOK_ENC_KEY.");
        }
    }

    /** A new signing secret: {@code whsec_} plus 32 random bytes in Base64URL. */
    public static IssuedSecret newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        String text = "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new IssuedSecret(text, text.substring(0, Math.min(14, text.length())));
    }

    public byte[] encrypt(String plaintext) {
        requireConfigured();
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream out = new ByteArrayOutputStream(IV_LENGTH + ciphertext.length);
            out.write(iv);
            out.write(ciphertext);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Webhook secret encryption failed.", ex);
        }
    }

    public String decrypt(byte[] stored) {
        requireConfigured();
        if (stored == null || stored.length <= IV_LENGTH) {
            throw new IllegalStateException("Stored webhook secret is malformed.");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key,
                    new GCMParameterSpec(TAG_BITS, Arrays.copyOfRange(stored, 0, IV_LENGTH)));
            byte[] plaintext = cipher.doFinal(
                    Arrays.copyOfRange(stored, IV_LENGTH, stored.length));
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("Webhook secret decryption failed.", ex);
        }
    }

    public record IssuedSecret(String value, String prefix) {
    }
}
