package com.cms.entry.mapper;

import com.cms.entry.domain.Entry;
import com.cms.entry.domain.EntryStatus;
import com.cms.entry.domain.EntryVersion;
import com.cms.entry.dto.EntryResponse;
import com.cms.entry.dto.EntryRevisionResponse;
import com.cms.entry.dto.EntryRevisionSummary;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class EntryMapper {

    public EntryResponse toResponse(Entry entry, String typeUid) {
        return new EntryResponse(
                entry.getId(),
                typeUid,
                entry.getTitle(),
                entry.getStatus().wireValue(),
                entry.getAuthorId(),
                entry.getLocale(),
                entry.getCreatedAt(),
                entry.getUpdatedAt(),
                entry.getData(),
                entry.getSlug(),
                entry.getTranslationGroupId(),
                entry.getVersion(),
                entry.getPublishedAt(),
                entry.getScheduledAt(),
                entry.getPublishedRevision(),
                hasUnpublishedChanges(entry));
    }

    public EntryRevisionSummary toSummary(EntryVersion version) {
        return new EntryRevisionSummary(
                version.getVersion(),
                version.getSchemaVersion(),
                EntryStatus.fromWire(version.getStatus())
                        .map(EntryStatus::wireValue)
                        .orElse(version.getStatus()),
                version.getCreatedBy(),
                version.getCreatedAt(),
                version.getNote());
    }

    public EntryRevisionResponse toRevision(EntryVersion version) {
        return new EntryRevisionResponse(
                version.getVersion(),
                version.getSchemaVersion(),
                EntryStatus.fromWire(version.getStatus())
                        .map(EntryStatus::wireValue)
                        .orElse(version.getStatus()),
                version.getData(),
                version.getCreatedBy(),
                version.getCreatedAt(),
                version.getNote());
    }

    private boolean hasUnpublishedChanges(Entry entry) {
        boolean differs = entry.getPublishedData() != null
                && !Objects.equals(entry.getPublishedData(), entry.getData());
        return differs || (entry.getStatus() != EntryStatus.PUBLISHED && entry.getPublishedData() != null);
    }
}
