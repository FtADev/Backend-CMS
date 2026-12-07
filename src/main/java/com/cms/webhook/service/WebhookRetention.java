package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import com.cms.webhook.repository.WebhookRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Deletes delivery rows older than the configured retention window. */
@Component
public class WebhookRetention {

    private static final Logger log = LoggerFactory.getLogger(WebhookRetention.class);

    private final WebhookRepository webhooks;
    private final WebhookProperties properties;

    public WebhookRetention(WebhookRepository webhooks, WebhookProperties properties) {
        this.webhooks = webhooks;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${cms.webhooks.retention-interval-ms:3600000}",
            initialDelayString = "${cms.webhooks.retention-interval-ms:3600000}")
    public void prune() {
        int removed = webhooks.pruneOlderThan(Instant.now().minus(properties.retention()));
        if (removed > 0) {
            log.info("webhook_deliveries_pruned count={}", removed);
        }
    }
}
