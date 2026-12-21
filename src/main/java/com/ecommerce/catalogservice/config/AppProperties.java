package com.ecommerce.catalogservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** Settings under the "app" prefix in application.yml. */
@ConfigurationProperties(prefix = "app")
public record AppProperties(@DefaultValue Outbox outbox, @DefaultValue Cache cache, @DefaultValue Search search,
                            @DefaultValue Topics topics) {

    public record Outbox(@DefaultValue("500") long pollIntervalMs,
                         @DefaultValue("100") int batchSize,
                         @DefaultValue("7d") Duration retention) {
    }

    /**
     * Redis caches for the public reads: product:{id} for product pages and stock:{id} for stock hints.
     * At or below lowStockThreshold, stock shows as LOW_STOCK ("Only 3 left").
     */
    public record Cache(@DefaultValue("10m") Duration productTtl,
                        @DefaultValue("1h") Duration stockTtl,
                        @DefaultValue("5") int lowStockThreshold) {
    }

    /** OpenSearch for GET /products and /search. When it is off or down, the same queries go to Catalog DB. */
    public record Search(@DefaultValue("true") boolean enabled,
                         @DefaultValue("http://localhost:9200") String baseUrl,
                         @DefaultValue("catalog-items") String index,
                         @DefaultValue("1s") Duration connectTimeout,
                         @DefaultValue("2s") Duration readTimeout) {
    }

    public record Topics(@DefaultValue("order.created") String orderCreated,
                         @DefaultValue("order.status-changed") String orderStatusChanged,
                         @DefaultValue("item.reserved") String itemReserved,
                         @DefaultValue("item.rejected") String itemRejected,
                         @DefaultValue("item.updated") String itemUpdated,
                         @DefaultValue("3") int partitions,
                         @DefaultValue("1") int replicas) {
    }
}
