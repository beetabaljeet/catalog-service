package com.ecommerce.catalogservice.model;

/** Stock hint for one item, from the Redis stock cache or Catalog DB. */
public record StockResponse(String catalogItemId, int availableQuantity, StockStatus status) {
}
