package com.cms.publishing.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Emits a structured lifecycle line only after the publishing transaction committed. */
@Component
public class PublishingEventLogger {

    private static final Logger log = LoggerFactory.getLogger(PublishingEventLogger.class);

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = false)
    public void onPublishingEvent(PublishingEvent event) {
        log.info("publishing_event type={} entryId={} contentType={} locale={} status={} actorId={} reason={}",
                event.type(), event.entryId(), event.contentType(), event.locale(),
                event.status(), event.actorId(), event.reason());
    }
}
