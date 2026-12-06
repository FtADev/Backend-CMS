package com.cms.media.domain;

import java.util.Arrays;
import java.util.Optional;

/** Public serving is an explicit opt-in; uploads default to PRIVATE. */
public enum MediaVisibility {

    PRIVATE("Private"),
    PUBLIC("Public");

    private final String wireValue;

    MediaVisibility(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static Optional<MediaVisibility> fromWire(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(item -> item.wireValue.equalsIgnoreCase(value)
                        || item.name().equalsIgnoreCase(value))
                .findFirst();
    }
}
