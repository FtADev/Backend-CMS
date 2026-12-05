package com.cms.contenttype.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One field definition. `key` is the immutable machine key the frontend's `Entry.data`
 * is keyed by; `name` is only the display label.
 */
@Entity
@Table(name = "content_type_fields")
public class ContentTypeField {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "content_type_id", nullable = false)
    private ContentType contentType;

    @Column(nullable = false, length = 64)
    private String key;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, length = 32)
    private String type;

    @Column(nullable = false)
    private boolean required;

    @Column(nullable = false)
    private boolean localized;

    @Column
    private String help;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<String> options;

    @Column(name = "target_uid", length = 64)
    private String targetUid;

    @Column(length = 8)
    private String cardinality;

    @Column(name = "min_value", precision = 20, scale = 6)
    private BigDecimal minValue;

    @Column(name = "max_value", precision = 20, scale = 6)
    private BigDecimal maxValue;

    @Column(name = "min_length")
    private Integer minLength;

    @Column(name = "max_length")
    private Integer maxLength;

    @Column
    private Integer precision;

    @Column(nullable = false)
    private boolean multiple;

    @Column(name = "component_uid", length = 64)
    private String componentUid;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "component_uids", columnDefinition = "jsonb")
    private List<String> componentUids;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "media_types", columnDefinition = "jsonb")
    private List<String> mediaTypes;

    @Column(name = "public_read", nullable = false)
    private boolean publicRead = true;

    /** Preserved frontend `FieldDef.legacy` metadata; never interpreted by the backend. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> legacy;

    @Column(nullable = false)
    private int position;

    protected ContentTypeField() {
    }

    public ContentTypeField(ContentType contentType) {
        this.id = UUID.randomUUID();
        this.contentType = contentType;
    }

    void attach(ContentType contentType) {
        this.contentType = contentType;
    }

    public UUID getId() {
        return id;
    }

    public ContentType getContentType() {
        return contentType;
    }

    public String getKey() {
        return key;
    }

    public String getName() {
        return name;
    }

    public String getType() {
        return type;
    }

    public boolean isRequired() {
        return required;
    }

    public boolean isLocalized() {
        return localized;
    }

    public String getHelp() {
        return help;
    }

    public List<String> getOptions() {
        return options;
    }

    public String getTargetUid() {
        return targetUid;
    }

    public String getCardinality() {
        return cardinality;
    }

    public BigDecimal getMinValue() {
        return minValue;
    }

    public BigDecimal getMaxValue() {
        return maxValue;
    }

    public Integer getMinLength() {
        return minLength;
    }

    public Integer getMaxLength() {
        return maxLength;
    }

    public Integer getPrecision() {
        return precision;
    }

    public boolean isMultiple() {
        return multiple;
    }

    public String getComponentUid() {
        return componentUid;
    }

    public List<String> getComponentUids() {
        return componentUids;
    }

    public List<String> getMediaTypes() {
        return mediaTypes;
    }

    public boolean isPublicRead() {
        return publicRead;
    }

    public Map<String, String> getLegacy() {
        return legacy;
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public void configure(String name,
                          String type,
                          boolean required,
                          boolean localized,
                          String help,
                          List<String> options,
                          String targetUid,
                          String cardinality,
                          BigDecimal minValue,
                          BigDecimal maxValue,
                          Integer minLength,
                          Integer maxLength,
                          Integer precision,
                          boolean multiple,
                          String componentUid,
                          List<String> componentUids,
                          List<String> mediaTypes,
                          boolean publicRead,
                          Map<String, String> legacy) {
        this.name = name;
        this.type = type;
        this.required = required;
        this.localized = localized;
        this.help = help;
        this.options = options == null ? null : new ArrayList<>(options);
        this.targetUid = targetUid;
        this.cardinality = cardinality;
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.minLength = minLength;
        this.maxLength = maxLength;
        this.precision = precision;
        this.multiple = multiple;
        this.componentUid = componentUid;
        this.componentUids = componentUids == null ? null : new ArrayList<>(componentUids);
        this.mediaTypes = mediaTypes == null ? null : new ArrayList<>(mediaTypes);
        this.publicRead = publicRead;
        this.legacy = legacy == null ? null : new LinkedHashMap<>(legacy);
    }
}
