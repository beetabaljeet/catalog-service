package com.ecommerce.catalogservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * An item for sale. Catalog DB is the source of truth for its price and stock.
 * Reservations change availableQuantity with conditional SQL updates (see CatalogItemRepository) that also bump
 * version, so an admin edit based on an older read fails with a conflict instead of overwriting the stock.
 */
@Entity
@Table(name = "catalog_items")
public class CatalogItem {

    @Id
    private String id;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false)
    private String category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private int availableQuantity;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected CatalogItem() {
        // for JPA
    }

    public CatalogItem(String id, String title, String description, String category, BigDecimal price,
                       int availableQuantity, boolean active, Instant now) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.category = category;
        this.price = price;
        this.availableQuantity = availableQuantity;
        this.active = active;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateDetails(String title, String description, String category, BigDecimal price, boolean active,
                              Instant now) {
        this.title = title;
        this.description = description;
        this.category = category;
        this.price = price;
        this.active = active;
        this.updatedAt = now;
    }

    public void setAvailableQuantity(int availableQuantity, Instant now) {
        if (availableQuantity < 0) {
            throw new IllegalArgumentException("Stock can't be negative");
        }
        this.availableQuantity = availableQuantity;
        this.updatedAt = now;
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getCategory() {
        return category;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getAvailableQuantity() {
        return availableQuantity;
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

    public long getVersion() {
        return version;
    }
}
