package com.cms.entry.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One entry. `data` is the working JSONB document keyed by content-type field keys;
 * `publishedData` is reserved for Phase 7 and is never written here.
 */
@Entity
@Table(name = "entries")
public class Entry {

    @Id
    private UUID id;

    @Column(name = "content_type_id", nullable = false, updatable = false)
    private UUID contentTypeId;

    @Column(name = "translation_group_id", nullable = false, updatable = false)
    private UUID translationGroupId;

    @Column(nullable = false, length = 16, updatable = false)
    private String locale;

    @Column(length = 200)
    private String slug;

    @Column(nullable = false, length = 300)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EntryStatus status = EntryStatus.DRAFT;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode data;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "published_data", columnDefinition = "jsonb")
    private JsonNode publishedData;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "published_revision")
    private Integer publishedRevision;

    @Column(name = "author_id")
    private UUID authorId;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Entry() {
    }

    public Entry(UUID id, UUID contentTypeId, UUID translationGroupId, String locale,
                 String title, String slug, JsonNode data, UUID authorId, UUID actorId) {
        this.id = id;
        this.contentTypeId = contentTypeId;
        this.translationGroupId = translationGroupId;
        this.locale = locale;
        this.title = title;
        this.slug = slug;
        this.data = data;
        this.authorId = authorId;
        this.createdBy = actorId;
        this.updatedBy = actorId;
        this.status = EntryStatus.DRAFT;
    }

    public void replaceContent(String title, String slug, JsonNode data, UUID actorId) {
        this.title = title;
        this.slug = slug;
        this.data = data;
        this.updatedBy = actorId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getContentTypeId() {
        return contentTypeId;
    }

    public UUID getTranslationGroupId() {
        return translationGroupId;
    }

    public String getLocale() {
        return locale;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }

    public EntryStatus getStatus() {
        return status;
    }

    public JsonNode getData() {
        return data;
    }

    public JsonNode getPublishedData() {
        return publishedData;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public Integer getPublishedRevision() {
        return publishedRevision;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
