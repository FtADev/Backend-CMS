package com.cms.apiclient.service;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ApiClientTokensTest {

    @Test
    void issuesTheDocumentedFormatAndStoresOnlyAHash() {
        ApiClientTokens.Issued issued = ApiClientTokens.issue();

        assertThat(issued.rawToken()).matches("^fca_[A-Za-z0-9]{12}_[A-Za-z0-9_-]{43}$");
        assertThat(issued.publicId()).hasSize(12);
        assertThat(issued.secret()).hasSize(43);
        assertThat(issued.secretHash()).hasSize(64).matches("^[0-9a-f]{64}$");
        assertThat(issued.rawToken()).doesNotContain(issued.secretHash());
        assertThat(issued.tokenPrefix()).startsWith("fca_" + issued.publicId());
    }

    @Test
    void issuesUniqueSecretsAndPublicIds() {
        Set<String> tokens = new HashSet<>();
        Set<String> publicIds = new HashSet<>();
        for (int i = 0; i < 25; i++) {
            ApiClientTokens.Issued issued = ApiClientTokens.issue();
            tokens.add(issued.rawToken());
            publicIds.add(issued.publicId());
        }
        assertThat(tokens).hasSize(25);
        assertThat(publicIds).hasSize(25);
    }

    @Test
    void parsesThePublicIdAndVerifiesTheSecret() {
        ApiClientTokens.Issued issued = ApiClientTokens.issue();

        assertThat(ApiClientTokens.parsePublicId(issued.rawToken())).contains(issued.publicId());
        assertThat(ApiClientTokens.matches(issued.rawToken(), issued.secretHash())).isTrue();
        assertThat(ApiClientTokens.matches(issued.rawToken(), "0".repeat(64))).isFalse();
        assertThat(ApiClientTokens.matches("fca_bad", issued.secretHash())).isFalse();
        assertThat(ApiClientTokens.parsePublicId("rt_abc")).isEmpty();
        assertThat(ApiClientTokens.parsePublicId(null)).isEmpty();
    }

    @Test
    void rotationKeepsThePublicIdAndChangesTheSecret() {
        ApiClientTokens.Issued first = ApiClientTokens.issue();
        ApiClientTokens.Issued rotated = ApiClientTokens.rotate(first.publicId());

        assertThat(rotated.publicId()).isEqualTo(first.publicId());
        assertThat(rotated.rawToken()).isNotEqualTo(first.rawToken());
        assertThat(rotated.secretHash()).isNotEqualTo(first.secretHash());
        assertThat(ApiClientTokens.matches(first.rawToken(), rotated.secretHash())).isFalse();
    }
}
