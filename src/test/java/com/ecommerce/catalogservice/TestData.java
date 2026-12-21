package com.ecommerce.catalogservice;

import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.model.CatalogItem;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

public final class TestData {

    public static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private TestData() {
    }

    public static AppProperties properties() {
        return properties(true);
    }

    public static AppProperties properties(boolean searchEnabled) {
        return new AppProperties(
                new AppProperties.Outbox(500, 100, Duration.ofDays(7)),
                new AppProperties.Cache(Duration.ofMinutes(10), Duration.ofHours(1), 5),
                new AppProperties.Search(searchEnabled, "http://opensearch:9200", "catalog-items",
                        Duration.ofSeconds(1), Duration.ofSeconds(2)),
                new AppProperties.Topics("order.created", "order.status-changed", "item.reserved", "item.rejected",
                        "item.updated", 3, 1));
    }

    public static CatalogItem item(String id, String price, int available) {
        return new CatalogItem(id, title(id), "Breakfast cereal", "cereal", new BigDecimal(price), available, true, NOW);
    }

    public static CatalogItem inactiveItem(String id, String price, int available) {
        return new CatalogItem(id, title(id), "Breakfast cereal", "cereal", new BigDecimal(price), available, false, NOW);
    }

    public static CatalogEvents.OrderCreated order(UUID orderId, CatalogEvents.Line... lines) {
        return new CatalogEvents.OrderCreated(orderId, "cust-42", List.of(lines));
    }

    public static CatalogEvents.Line line(String id, int quantity, String unitPrice) {
        return new CatalogEvents.Line(id, quantity, new BigDecimal(unitPrice));
    }

    private static String title(String id) {
        return Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }
}
