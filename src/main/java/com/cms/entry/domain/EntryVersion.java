package com.cms.entry.domain;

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

/** Immutable snapshot of one entry write. Rows are only inserted, never updated. */
@Entity
@Table(name = "entry_versions")
public class EntryVersion {

    @Id
    private UUID id;

    @Column(name = "entry_id", nullable = false, updatable = false)
    private UUID entryId;

    @Column(nullable = false, updatable = false)
    private int version;

    @Column(name = "schema_version", nullable = false, updatable = false)
    private int schemaVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb", updatable = false)
    private JsonNode data;

    @Column(nullable = false, length = 20, updatable = false)
    private String status;

    @Column(nullable = false, updatable = false)
    private boolean published;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(length = 200, updatable = false)
    private String note;

    protected EntryVersion() {
    }

    public EntryVersion(UUID entryId, int version, int schemaVersion, JsonNode data,
                        EntryStatus status, UUID createdBy, String note) {
        this(entryId, version, schemaVersion, data, status, createdBy, note, false);
    }

    public EntryVersion(UUID entryId, int version, int schemaVersion, JsonNode data,
                        EntryStatus status, UUID createdBy, String note, boolean published) {
        this.id = UUID.randomUUID();
        this.entryId = entryId;
        this.version = version;
        this.schemaVersion = schemaVersion;
        this.data = data;
        this.status = status.name();
        this.published = published;
        this.createdBy = createdBy;
        this.note = note;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEntryId() {
        return entryId;
    }

    public int getVersion() {
        return version;
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }

    public JsonNode getData() {
        return data;
    }

    public String getStatus() {
        return status;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getNote() {
        return note;
    }

    public boolean isPublished() {
        return published;
    }
}
