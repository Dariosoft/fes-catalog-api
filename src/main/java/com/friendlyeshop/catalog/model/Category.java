package com.friendlyeshop.catalog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;

@Entity
@Table(name = "categories")
@Getter
public class Category {

    @Id
    private UUID id;

    @Column(name = "owner_account_id", nullable = false)
    private UUID ownerAccountId;

    @Column(name = "name", nullable = false, length = 30)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "background_color", length = 7)
    private String backgroundColor;

    @Column(name = "border_color", length = 7)
    private String borderColor;

    @Column(name = "background_color_enabled", nullable = false)
    private boolean backgroundColorEnabled = true;

    @Column(name = "border_color_enabled", nullable = false)
    private boolean borderColorEnabled = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Category() {
    }

    public static Category create(UUID ownerAccountId, String name) {
        return create(ownerAccountId, name, 1);
    }

    public static Category create(UUID ownerAccountId, String name, int sortOrder) {
        Category category = new Category();
        category.id = UUID.randomUUID();
        category.ownerAccountId = ownerAccountId;
        category.name = name;
        category.sortOrder = sortOrder;
        return category;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void changeSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public void updateColors(String backgroundColor, String borderColor) {
        updateColors(backgroundColor, borderColor, backgroundColorEnabled, borderColorEnabled);
    }

    public void updateColors(String backgroundColor, String borderColor,
            boolean backgroundColorEnabled, boolean borderColorEnabled) {
        if (backgroundColor != null) {
            this.backgroundColor = backgroundColor;
        }
        if (borderColor != null) {
            this.borderColor = borderColor;
        }
        this.backgroundColorEnabled = backgroundColorEnabled;
        this.borderColorEnabled = borderColorEnabled;
    }

    public boolean belongsTo(UUID accountId) {
        return Objects.equals(ownerAccountId, accountId);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
