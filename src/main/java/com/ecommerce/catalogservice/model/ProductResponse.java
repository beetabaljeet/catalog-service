package com.ecommerce.catalogservice.model;

import java.math.BigDecimal;

/** A product as the public API, the Redis product cache and the OpenSearch index hold it. Stock is kept apart. */
public record ProductResponse(String id, String title, String description, String category, BigDecimal price,
                              boolean active, long version) {

    public static ProductResponse from(CatalogItem item) {
        return new ProductResponse(item.getId(), item.getTitle(), item.getDescription(), item.getCategory(),
                item.getPrice(), item.isActive(), item.getVersion());
    }
}
