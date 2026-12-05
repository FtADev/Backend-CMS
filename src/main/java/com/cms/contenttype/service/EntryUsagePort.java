package com.cms.contenttype.service;

import java.util.UUID;

/**
 * Tells the content-type module whether a schema already has entries. Phase 4 ships the
 * no-entries adapter because entries arrive in Phase 5; that module will replace this
 * bean with a real query. Keeping it behind a port keeps the guard in place and tested.
 */
public interface EntryUsagePort {

    boolean hasEntries(UUID contentTypeId);
}
