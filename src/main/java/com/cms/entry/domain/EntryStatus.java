package com.cms.entry.domain;

import java.util.Arrays;
import java.util.Optional;

/** Entry lifecycle. The wire contract uses the frontend's display strings. */
public enum EntryStatus {

    DRAFT("Draft"),
    IN_REVIEW("In Review"),
    SCHEDULED("Scheduled"),
    PUBLISHED("Published"),
    ARCHIVED("Archived");

    private final String wireValue;

    EntryStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static Optional<EntryStatus> fromWire(String value) {
        return Arrays.stream(values())
                .filter(status -> status.wireValue.equalsIgnoreCase(value)
                        || status.name().equalsIgnoreCase(value))
                .findFirst();
    }
}
