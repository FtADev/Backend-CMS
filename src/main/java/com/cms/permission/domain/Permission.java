package com.cms.permission.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "permissions")
public class Permission {

    @Id
    private UUID id;

    @Column(nullable = false, length = 40)
    private String module;

    @Column(nullable = false, length = 20)
    private String action;

    protected Permission() {
    }

    public UUID getId() {
        return id;
    }

    public String getModule() {
        return module;
    }

    public String getAction() {
        return action;
    }
}
