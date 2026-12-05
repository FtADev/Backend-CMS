package com.cms.contenttype.service;

import org.springframework.stereotype.Component;

import java.util.UUID;

/** Phase 4 adapter: no entries can exist before the Phase 5 entries module lands. */
@Component
public class NoEntriesUsage implements EntryUsagePort {

    @Override
    public boolean hasEntries(UUID contentTypeId) {
        return false;
    }
}
