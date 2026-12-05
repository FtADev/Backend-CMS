package com.cms.contenttype.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A content type, single type or component. `uid` is the frontend `Schema.id`. */
@Entity
@Table(name = "content_types")
public class ContentType {

    @Id
    private UUID id;

    @Column(nullable = false, length = 64)
    private String uid;

    @Column(name = "api_id", nullable = false, length = 64)
    private String apiId;

    @Column(nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ContentTypeKind kind;

    @Column(length = 40)
    private String icon;

    @Column
    private String description;

    @Column(nullable = false)
    private int version;

    @Column(name = "title_field", length = 64)
    private String titleField;

    @Column(name = "public_api_enabled", nullable = false)
    private boolean publicApiEnabled = true;

    @Column(nullable = false)
    private boolean active = true;

    /** Preserved frontend `Schema.legacy` metadata; never interpreted by the backend. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> legacy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "contentType", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position ASC")
    private List<ContentTypeField> fields = new ArrayList<>();

    protected ContentType() {
    }

    public ContentType(UUID id, String uid, String apiId, String name, ContentTypeKind kind,
                       String icon, String description, String titleField, Map<String, String> legacy) {
        this.id = id;
        this.uid = uid;
        this.apiId = apiId;
        this.name = name;
        this.kind = kind;
        this.icon = icon;
        this.description = description;
        this.titleField = titleField;
        this.legacy = copy(legacy);
        this.version = 1;
        this.publicApiEnabled = true;
        this.active = true;
    }

    public UUID getId() {
        return id;
    }

    public String getUid() {
        return uid;
    }

    public String getApiId() {
        return apiId;
    }

    public String getName() {
        return name;
    }

    public ContentTypeKind getKind() {
        return kind;
    }

    public String getIcon() {
        return icon;
    }

    public String getDescription() {
        return description;
    }

    public int getVersion() {
        return version;
    }

    public String getTitleField() {
        return titleField;
    }

    public boolean isPublicApiEnabled() {
        return publicApiEnabled;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<ContentTypeField> getFields() {
        return fields;
    }

    public void describe(String name, String description, String icon) {
        this.name = name;
        this.description = description;
        this.icon = icon;
    }

    public void changeApiId(String apiId) {
        this.apiId = apiId;
    }

    public void changeTitleField(String titleField) {
        this.titleField = titleField;
    }

    public Map<String, String> getLegacy() {
        return legacy;
    }

    public void changeLegacy(Map<String, String> legacy) {
        this.legacy = copy(legacy);
    }

    public void bumpVersion() {
        this.version = this.version + 1;
    }

    public void addField(ContentTypeField field) {
        field.attach(this);
        this.fields.add(field);
    }

    public void removeField(ContentTypeField field) {
        this.fields.remove(field);
    }

    private static Map<String, String> copy(Map<String, String> value) {
        return value == null ? null : new LinkedHashMap<>(value);
    }

}
