package com.ecommerce.catalogservice.messaging;

import com.ecommerce.catalogservice.model.CatalogItem;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Payloads of the events catalog service publishes and reads. See docs/event-contracts.md. */
public final class CatalogEvents {

    public static final String ITEM_RESERVED = "ItemReserved";
    public static final String ITEM_REJECTED = "ItemRejected";
    public static final String ITEM_UPDATED = "ItemUpdated";

    private CatalogEvents() {
    }

    /** One line of an order, as order service sends it in order.created and order.status-changed. */
    public record Line(String catalogItemId, int quantity, BigDecimal unitPrice) {
    }

    /** order.created, read by catalog. */
    public record OrderCreated(UUID orderId, String customerId, List<Line> items) {
    }

    /** order.status-changed, read by catalog. Only to = CANCELLED or REJECTED matters here. */
    public record OrderStatusChanged(UUID orderId, String customerId, String from, String to) {
    }

    /** item.reserved: stock was taken for every line, at catalog's current price. Keyed by orderId. */
    public record ItemReserved(UUID orderId, String customerId, List<Line> items) {
    }

    /** item.rejected: nothing was taken. Keyed by orderId. */
    public record ItemRejected(UUID orderId, String customerId, String reason) {
    }

    /**
     * item.updated: the item's current price, details and stock, keyed by catalogItemId. Sent after every change,
     * so cart service (and any other local copy) can keep up. Consumers keep the highest version.
     */
    public record ItemUpdated(String catalogItemId, String title, String category, BigDecimal price,
                              int availableQuantity, boolean active, long version) {

        public static ItemUpdated of(CatalogItem item) {
            return new ItemUpdated(item.getId(), item.getTitle(), item.getCategory(), item.getPrice(),
                    item.getAvailableQuantity(), item.isActive(), item.getVersion());
        }
    }
}
