package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookCryptoTest {

    private static final String KEY =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptsWithAFreshIvAndRoundTrips() {
        WebhookCrypto crypto = new WebhookCrypto(properties(KEY), new MockEnvironment());
        byte[] first = crypto.encrypt("whsec_example");
        byte[] second = crypto.encrypt("whsec_example");

        assertThat(first).isNotEqualTo(second);
        assertThat(crypto.decrypt(first)).isEqualTo("whsec_example");
        assertThat(crypto.decrypt(second)).isEqualTo("whsec_example");
        assertThat(new String(first, 0, 12, StandardCharsets.ISO_8859_1))
                .isNotEqualTo("whsec_example");
    }

    @Test
    void rejectsTamperedCiphertext() {
        WebhookCrypto crypto = new WebhookCrypto(properties(KEY), new MockEnvironment());
        byte[] ciphertext = crypto.encrypt("whsec_example");
        ciphertext[ciphertext.length - 1] = (byte) (ciphertext[ciphertext.length - 1] ^ 1);

        assertThatThrownBy(() -> crypto.decrypt(ciphertext))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingKeyIsNotConfiguredOutsideProduction() {
        WebhookCrypto crypto = new WebhookCrypto(properties(null), new MockEnvironment());
        assertThat(crypto.configured()).isFalse();
        assertThatThrownBy(() -> crypto.encrypt("x")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void productionRequiresTheKey() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("prod");
        assertThatThrownBy(() -> new WebhookCrypto(properties(null), production))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CMS_WEBHOOK_ENC_KEY");
    }

    @Test
    void rejectsAWrongKeyLength() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new WebhookCrypto(properties(shortKey), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void productionRejectsTestOnlyTlsSwitches() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("prod");
        assertThatThrownBy(() -> new WebhookCrypto(
                new WebhookProperties(KEY, null, null, null, null, null, null, null,
                        null, null, true, false), production))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trust-all-tls");
    }

    private static WebhookProperties properties(String key) {
        return new WebhookProperties(key, null, null, null, null, null, Duration.ofDays(30),
                null, null, null, false, false);
    }
}
