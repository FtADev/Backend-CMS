package com.cms.webhook.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The eleven documented subscription events and the activity action each maps to. */
public enum WebhookEventType {

    CONTENT_CREATED("content.created", "entry.created"),
    CONTENT_UPDATED("content.updated", "entry.updated"),
    CONTENT_PUBLISHED("content.published", "content.published"),
    CONTENT_UNPUBLISHED("content.unpublished", "content.unpublished"),
    CONTENT_DELETED("content.deleted", "entry.deleted"),
    MEDIA_UPLOADED("media.uploaded", "media.uploaded"),
    MEDIA_DELETED("media.deleted", "media.deleted"),
    USER_CREATED("user.created", "user.created"),
    USER_UPDATED("user.updated", "user.updated"),
    ROLE_UPDATED("role.updated", "role.updated"),
    SETTINGS_UPDATED("settings.updated", "settings.updated");

    private final String value;
    private final String action;

    WebhookEventType(String value, String action) {
        this.value = value;
        this.action = action;
    }

    public String value() {
        return value;
    }

    public String action() {
        return action;
    }

    public static Optional<WebhookEventType> fromAction(String action) {
        if (action == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(type -> type.action.equals(action))
                .findFirst();
    }

    public static Optional<WebhookEventType> fromValue(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String candidate = value.trim();
        return Arrays.stream(values())
                .filter(type -> type.value.equals(candidate))
                .findFirst();
    }

    public static List<String> valuesList() {
        return Arrays.stream(values()).map(WebhookEventType::value).toList();
    }
}
