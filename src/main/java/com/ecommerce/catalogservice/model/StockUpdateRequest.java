package com.ecommerce.catalogservice.model;

import jakarta.validation.constraints.Min;

/**
 * PATCH /products/{id}/stock. Send exactly one: availableQuantity sets the count (after a stock take),
 * adjustBy adds or removes units atomically (a delivery of 20 is adjustBy 20), so it can't overwrite a
 * reservation made at the same moment.
 */
public record StockUpdateRequest(@Min(0) Integer availableQuantity, Integer adjustBy) {
}
