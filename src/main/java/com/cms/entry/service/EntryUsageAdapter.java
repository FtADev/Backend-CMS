package com.cms.entry.service;

import com.cms.contenttype.service.EntryUsagePort;
import com.cms.entry.repository.EntryReferenceLookup;
import com.cms.entry.repository.EntryRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Real Phase 5 implementation of the content-type usage guard. Structural schema edits
 * and type deletion now consult actual entry rows; component deletion additionally checks
 * stored block values so an orphaned component cannot silently break an old entry.
 */
@Component
public class EntryUsageAdapter implements EntryUsagePort {

    private final EntryRepository entries;
    private final EntryReferenceLookup referenceLookup;

    public EntryUsageAdapter(EntryRepository entries, EntryReferenceLookup referenceLookup) {
        this.entries = entries;
        this.referenceLookup = referenceLookup;
    }

    @Override
    public boolean hasEntries(UUID contentTypeId) {
        return entries.countByContentTypeId(contentTypeId) > 0;
    }

    @Override
    public boolean componentValuesExist(String componentUid) {
        return referenceLookup.componentUsedInEntryData(componentUid);
    }
}
