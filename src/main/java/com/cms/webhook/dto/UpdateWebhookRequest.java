package com.cms.webhook.dto;

import java.util.List;

public record UpdateWebhookRequest(
        String name,
        String url,
        List<String> events,
        Boolean enabled) {
}
