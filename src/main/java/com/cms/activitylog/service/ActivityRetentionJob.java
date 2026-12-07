package com.cms.activitylog.service;

import com.cms.activitylog.repository.ActivityLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Retention is bounded and never touches recent rows: only rows older than the configured
 * window (default 365 days) are deleted, in one short statement.
 */
@Component
public class ActivityRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(ActivityRetentionJob.class);

    private final ActivityLogRepository logs;
    private final int retentionDays;

    public ActivityRetentionJob(ActivityLogRepository logs,
                               @Value("${cms.activity.retention-days:365}") int retentionDays) {
        this.logs = logs;
        this.retentionDays = Math.max(1, retentionDays);
    }

    @Scheduled(fixedDelayString = "${cms.activity.retention-interval-ms:3600000}",
            initialDelayString = "${cms.activity.retention-interval-ms:3600000}")
    public void prune() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(retentionDays));
        int removed = logs.pruneOlderThan(cutoff);
        if (removed > 0) {
            log.info("activity_logs_pruned count={} cutoff={}", removed, cutoff);
        }
    }
}
