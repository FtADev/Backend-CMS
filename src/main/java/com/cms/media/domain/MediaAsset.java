package com.cms.media.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** Media metadata. Bytes and absolute paths never appear in this entity. */
@Entity
@Table(name = "media_assets")
public class MediaAsset {

    @Id
    private UUID id;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Column(name = "storage_filename", nullable = false, length = 80)
    private String storageFilename;

    @Column(name = "relative_path", nullable = false, length = 300)
    private String relativePath;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "mime_type", nullable = false, length = 120)
    private String mimeType;

    @Enumerated(EnumType.STRING)
    @Column(name = "media_type", nullable = false, length = 16)
    private MediaKind mediaType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private MediaVisibility visibility = MediaVisibility.PRIVATE;

    @Column(length = 500)
    private String alt;

    @Column
    private String caption;

    @Column
    private String description;

    @Column(name = "checksum_sha256", nullable = false, length = 64)
    private String checksumSha256;

    @Column
    private Integer width;

    @Column
    private Integer height;

    @Column(name = "uploaded_by")
    private UUID uploadedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected MediaAsset() {
    }

    public MediaAsset(String originalFilename, String storageFilename, String relativePath,
                      long sizeBytes, String mimeType, MediaKind mediaType,
                      MediaVisibility visibility, String checksumSha256,
                      Integer width, Integer height, UUID uploadedBy) {
        this.id = UUID.randomUUID();
        this.originalFilename = originalFilename;
        this.storageFilename = storageFilename;
        this.relativePath = relativePath;
        this.sizeBytes = sizeBytes;
        this.mimeType = mimeType;
        this.mediaType = mediaType;
        this.visibility = visibility;
        this.checksumSha256 = checksumSha256;
        this.width = width;
        this.height = height;
        this.uploadedBy = uploadedBy;
    }

    public void describe(String alt, String caption, String description) {
        this.alt = alt;
        this.caption = caption;
        this.description = description;
    }

    public void changeVisibility(MediaVisibility visibility, String relativePath) {
        this.visibility = visibility;
        this.relativePath = relativePath;
    }

    public void replaceFile(String originalFilename, String storageFilename, String relativePath,
                            long sizeBytes, String mimeType, MediaKind mediaType,
                            String checksumSha256, Integer width, Integer height) {
        this.originalFilename = originalFilename;
        this.storageFilename = storageFilename;
        this.relativePath = relativePath;
        this.sizeBytes = sizeBytes;
        this.mimeType = mimeType;
        this.mediaType = mediaType;
        this.checksumSha256 = checksumSha256;
        this.width = width;
        this.height = height;
    }

    public void softDelete(Instant when) {
        this.deletedAt = when;
    }

    public UUID getId() {
        return id;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getStorageFilename() {
        return storageFilename;
    }

    public String getRelativePath() {
        return relativePath;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getMimeType() {
        return mimeType;
    }

    public MediaKind getMediaType() {
        return mediaType;
    }

    public MediaVisibility getVisibility() {
        return visibility;
    }

    public String getAlt() {
        return alt;
    }

    public String getCaption() {
        return caption;
    }

    public String getDescription() {
        return description;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public Integer getWidth() {
        return width;
    }

    public Integer getHeight() {
        return height;
    }

    public UUID getUploadedBy() {
        return uploadedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
