package com.cms.common.event;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataRedactorTest {

    @Test
    void removesSensitiveKeysAtEveryLevel() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("password", "hunter2");
        nested.put("apiKey", "key");
        nested.put("safe", "kept");

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("accessToken", "token");
        source.put("Authorization", "Bearer x");
        source.put("cookie", "session");
        source.put("private_key", "pem");
        source.put("nested", nested);

        Map<String, Object> redacted = MetadataRedactor.redact(source);

        assertThat(redacted).containsOnlyKeys("nested");
        assertThat((Map<String, Object>) redacted.get("nested")).containsOnlyKeys("safe");
    }

    @Test
    void boundsDepthLengthAndListSize() {
        String longValue = "x".repeat(MetadataRedactor.MAX_STRING + 100);
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < MetadataRedactor.MAX_LIST + 10; i++) {
            list.add("v" + i);
        }
        Map<String, Object> deep = Map.of("value", Map.of("value", Map.of("value",
                Map.of("value", Map.of("value", "too deep")))));

        Map<String, Object> redacted = MetadataRedactor.redact(Map.of(
                "long", longValue, "list", list, "deep", deep));

        assertThat((String) redacted.get("long")).hasSize(MetadataRedactor.MAX_STRING);
        assertThat((List<?>) redacted.get("list")).hasSize(MetadataRedactor.MAX_LIST);
        assertThat(redacted.get("deep")).isNull();
    }

    @Test
    void dropsNullsAndUnsupportedValues() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("nullValue", null);
        source.put("object", new Object());
        source.put("kept", 42);

        assertThat(MetadataRedactor.redact(source)).containsExactly(Map.entry("kept", 42));
    }
}
