package com.cms.webhook.dto;

import java.util.List;

public record CreateWebhookRequest(
        String name,
        String url,
        List<String> events,
        Boolean enabled) {
}
