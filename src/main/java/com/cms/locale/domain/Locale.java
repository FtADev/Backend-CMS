package com.cms.locale.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * A configured workspace locale. The code is the stable natural key and is never
 * rewritten; fallback_code is a plain foreign key so the fallback graph can be checked
 * for cycles by the service before persisting.
 */
@Entity
@Table(name = "locales")
public class Locale {

    @Id
    @Column(length = 16)
    private String code;

    @Column(nullable = false, length = 80)
    private String label;

    @Column(nullable = false, length = 3)
    private String direction;

    @Column(name = "fallback_code", length = 16)
    private String fallbackCode;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false)
    private int position;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Locale() {
    }

    public Locale(String code, String label, String direction, String fallbackCode,
                  boolean enabled, int position) {
        this.code = code;
        this.label = label;
        this.direction = direction;
        this.fallbackCode = fallbackCode;
        this.enabled = enabled;
        this.position = position;
    }

    public void describe(String label, String direction) {
        this.label = label;
        this.direction = direction;
    }

    public void changeFallback(String fallbackCode) {
        this.fallbackCode = fallbackCode;
    }

    public void changeEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public String getDirection() {
        return direction;
    }

    public String getFallbackCode() {
        return fallbackCode;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getPosition() {
        return position;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
