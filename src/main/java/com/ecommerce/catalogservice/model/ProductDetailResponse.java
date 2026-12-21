package com.ecommerce.catalogservice.model;

import java.math.BigDecimal;

/** GET /products/{id}: the product with its stock hint. */
public record ProductDetailResponse(String id, String title, String description, String category, BigDecimal price,
                                    StockStatus stockStatus, int availableQuantity) {

    public static ProductDetailResponse of(ProductResponse product, StockResponse stock) {
        return new ProductDetailResponse(product.id(), product.title(), product.description(), product.category(),
                product.price(), stock.status(), stock.availableQuantity());
    }
}
