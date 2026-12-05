package com.cms.contenttype.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Immutable snapshot of a content type at one schema version. */
@Entity
@Table(name = "content_type_versions")
public class ContentTypeVersion {

    @Id
    private UUID id;

    @Column(name = "content_type_id", nullable = false)
    private UUID contentTypeId;

    @Column(nullable = false)
    private int version;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode snapshot;

    @Column(name = "created_by")
    private UUID createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ContentTypeVersion() {
    }

    public ContentTypeVersion(UUID contentTypeId, int version, JsonNode snapshot, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.contentTypeId = contentTypeId;
        this.version = version;
        this.snapshot = snapshot;
        this.createdBy = createdBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getContentTypeId() {
        return contentTypeId;
    }

    public int getVersion() {
        return version;
    }

    public JsonNode getSnapshot() {
        return snapshot;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
