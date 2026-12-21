package com.ecommerce.catalogservice.model;

/** What a product page shows. Only a hint: the real check is the reservation at order time. */
public enum StockStatus {
    IN_STOCK, LOW_STOCK, OUT_OF_STOCK, UNAVAILABLE;

    public static StockStatus of(int available, boolean active, int lowStockThreshold) {
        if (!active) {
            return UNAVAILABLE;
        }
        if (available <= 0) {
            return OUT_OF_STOCK;
        }
        return available <= lowStockThreshold ? LOW_STOCK : IN_STOCK;
    }
}
