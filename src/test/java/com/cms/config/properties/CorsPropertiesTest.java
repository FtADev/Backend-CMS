package com.cms.config.properties;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorsPropertiesTest {

    @Test
    void rejectsWildcardBecauseCredentialsAreAllowed() {
        assertThatThrownBy(() -> new CorsProperties(List.of("*"), null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exact origins");
        assertThatThrownBy(() -> new CorsProperties(List.of("http://localhost:3000", " "), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsExactConfiguredOriginsAndFailsClosedWhenEmpty() {
        CorsProperties configured = new CorsProperties(
                List.of("http://localhost:3000", "https://cms.example.com"), null, null, null);
        assertThat(configured.allowedOrigins())
                .containsExactly("http://localhost:3000", "https://cms.example.com");

        CorsProperties empty = new CorsProperties(null, null, null, null);
        assertThat(empty.allowedOrigins()).isEmpty();
    }
}
