package com.cms.contenttype.domain;

import java.util.Optional;

/** Database kind plus the frontend's `Schema.kind` string. */
public enum ContentTypeKind {

    COLLECTION("Collection Type"),
    SINGLE("Single Type"),
    COMPONENT("Component");

    private final String wire;

    ContentTypeKind(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    /** Accepts the frontend wire value and the enum name, case-insensitively. */
    public static Optional<ContentTypeKind> fromWire(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String candidate = value.trim();
        for (ContentTypeKind kind : values()) {
            if (kind.wire.equalsIgnoreCase(candidate) || kind.name().equalsIgnoreCase(candidate)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

}
