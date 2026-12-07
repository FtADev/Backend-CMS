package com.cms.webhook.service;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookSignatureTest {

    @Test
    void signsTheExactBytesWithTheTimestampPrefix() throws Exception {
        String secret = "whsec_test_secret";
        byte[] body = "{\"id\":\"evt_1\",\"type\":\"content.published\"}"
                .getBytes(StandardCharsets.UTF_8);
        long timestamp = 1_800_000_000L;

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        mac.update(body);
        String expected = java.util.HexFormat.of().formatHex(mac.doFinal());

        assertThat(WebhookDeliveryWorker.sign(secret, timestamp, body)).isEqualTo(expected);
        assertThat(WebhookDeliveryWorker.verify(secret, timestamp, body, expected)).isTrue();
        assertThat(WebhookDeliveryWorker.verify(secret, timestamp,
                "{}".getBytes(StandardCharsets.UTF_8), expected)).isFalse();
        assertThat(WebhookDeliveryWorker.verify("another", timestamp, body, expected)).isFalse();
    }
}
