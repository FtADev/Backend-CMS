package com.cms.publishing.service;

import com.cms.publishing.dto.SchedulerResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Scheduler orchestration. It deliberately calls a separate bean ({@link PublishingService})
 * for each due id, so one failed entry rolls back only its own transaction; the next
 * due entry is still attempted. A tick never holds a transaction while sleeping or
 * while iterating over the whole batch.
 */
@Component
@ConditionalOnProperty(name = "cms.publishing.scheduler-enabled", havingValue = "true",
        matchIfMissing = true)
public class PublishingScheduler {

    private static final Logger log = LoggerFactory.getLogger(PublishingScheduler.class);

    private final PublishingService publishing;

    public PublishingScheduler(PublishingService publishing) {
        this.publishing = publishing;
    }

    @Scheduled(fixedDelayString = "${cms.publishing.scheduler-interval-ms:30000}",
            initialDelayString = "${cms.publishing.scheduler-initial-delay-ms:5000}")
    public void tick() {
        try {
            run();
        } catch (RuntimeException ex) {
            log.error("publishing_scheduler_tick_failed message={}", ex.getMessage());
        }
    }

    /** Also used by the manual operations endpoint; returns successful publications. */
    public SchedulerResult run() {
        List<UUID> ids = publishing.dueEntryIds();
        int processed = 0;
        for (UUID id : ids) {
            try {
                if (publishing.publishDue(id)) {
                    processed++;
                }
            } catch (RuntimeException ex) {
                // Never include entry data or exception messages that might contain it.
                log.error("publishing_scheduler_entry_failed entryId={} type={}",
                        id, ex.getClass().getSimpleName());
            }
        }
        return new SchedulerResult(processed);
    }
}
