package com.ecommerce.catalogservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;

/** One reserved item of an order, at catalog's price at the time of the reservation. */
@Embeddable
public class ReservationLine {

    @Column(name = "catalog_item_id", nullable = false)
    private String catalogItemId;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    protected ReservationLine() {
        // for JPA
    }

    public ReservationLine(String catalogItemId, int quantity, BigDecimal unitPrice) {
        this.catalogItemId = catalogItemId;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
    }

    public String getCatalogItemId() {
        return catalogItemId;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }
}
