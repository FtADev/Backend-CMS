package com.cms.delivery.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RichTextSanitizerTest {

    private final RichTextSanitizer sanitizer = new RichTextSanitizer();

    @Test
    void removesScriptsEventHandlersFramesAndUnsafeUrlsButKeepsFormatting() {
        String cleaned = sanitizer.clean("""
                <p onclick="steal()">Hello <strong>world</strong>
                <script>alert(1)</script>
                <a href="javascript:alert(1)" onmouseover="steal()">link</a>
                <img src="x" onerror="steal()">
                <iframe src="https://example.com"></iframe>
                </p>
                """);

        assertThat(cleaned)
                .contains("<p>Hello <strong>world</strong>")
                .contains("<a>link</a>")
                .doesNotContainIgnoringCase("script", "javascript:", "onclick", "onmouseover",
                        "onerror", "<img", "<iframe");
    }

    @Test
    void leavesNullAndBlankValuesUnchanged() {
        assertThat(sanitizer.clean(null)).isNull();
        assertThat(sanitizer.clean("   ")).isEqualTo("   ");
    }
}
