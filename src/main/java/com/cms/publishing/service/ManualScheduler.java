package com.cms.publishing.service;

import com.cms.publishing.dto.SchedulerResult;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Manual scheduler entry point. It shares the exact per-entry transaction used by the
 * scheduled tick, but is available even when the automatic scheduler is disabled.
 */
@Component
public class ManualScheduler {

    private final PublishingService publishing;

    public ManualScheduler(PublishingService publishing) {
        this.publishing = publishing;
    }

    public SchedulerResult run() {
        int processed = 0;
        for (UUID id : publishing.dueEntryIds()) {
            try {
                if (publishing.publishDue(id)) {
                    processed++;
                }
            } catch (RuntimeException ex) {
                // The endpoint reports only the successful count; one bad entry must not
                // prevent unrelated due entries from being processed.
                org.slf4j.LoggerFactory.getLogger(ManualScheduler.class)
                        .error("manual_publishing_entry_failed entryId={} type={}",
                                id, ex.getClass().getSimpleName());
            }
        }
        return new SchedulerResult(processed);
    }
}
