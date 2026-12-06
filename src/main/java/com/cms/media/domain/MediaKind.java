package com.cms.media.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Frontend `MediaKind`; the database stores the uppercase enum name. */
public enum MediaKind {

    IMAGE("Image"),
    DOCUMENT("Document"),
    VIDEO("Video"),
    AUDIO("Audio");

    private final String wireValue;

    MediaKind(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static Optional<MediaKind> fromWire(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(kind -> kind.wireValue.equalsIgnoreCase(value)
                        || kind.name().equalsIgnoreCase(value))
                .findFirst();
    }

    public static Optional<MediaKind> fromMimeType(String mimeType) {
        if (mimeType == null) {
            return Optional.empty();
        }
        String normalized = mimeType.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return Optional.of(IMAGE);
        }
        if (normalized.startsWith("audio/")) {
            return Optional.of(AUDIO);
        }
        if (normalized.startsWith("video/")) {
            return Optional.of(VIDEO);
        }
        return Optional.of(DOCUMENT);
    }
}
