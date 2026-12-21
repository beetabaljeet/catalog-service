package com.ecommerce.catalogservice.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Catalog's answer to one order: what it reserved, or why it said no. */
@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @Id
    private UUID orderId;

    private String customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReservationStatus status;

    private String reason;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "stock_reservation_lines", joinColumns = @JoinColumn(name = "order_id"))
    private List<ReservationLine> lines = new ArrayList<>();

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected StockReservation() {
        // for JPA
    }

    private StockReservation(UUID orderId, String customerId, ReservationStatus status, String reason,
                             List<ReservationLine> lines, Instant now) {
        this.orderId = orderId;
        this.customerId = customerId;
        this.status = status;
        this.reason = reason;
        this.lines = new ArrayList<>(lines);
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static StockReservation reserved(UUID orderId, String customerId, List<ReservationLine> lines, Instant now) {
        return new StockReservation(orderId, customerId, ReservationStatus.RESERVED, null, lines, now);
    }

    public static StockReservation rejected(UUID orderId, String customerId, String reason, Instant now) {
        return new StockReservation(orderId, customerId, ReservationStatus.REJECTED, reason, List.of(), now);
    }

    /** The cancel arrived before order.created: remember it, so the order is never reserved. */
    public static StockReservation cancelledBeforeReservation(UUID orderId, String customerId, Instant now) {
        return new StockReservation(orderId, customerId, ReservationStatus.RELEASED,
                "Order was cancelled before stock was reserved", List.of(), now);
    }

    public void markReleased(Instant now) {
        if (status != ReservationStatus.RESERVED) {
            throw new IllegalStateException("Only a RESERVED reservation can be released, this one is " + status);
        }
        status = ReservationStatus.RELEASED;
        updatedAt = now;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public String getReason() {
        return reason;
    }

    public List<ReservationLine> getLines() {
        return List.copyOf(lines);
    }
}
