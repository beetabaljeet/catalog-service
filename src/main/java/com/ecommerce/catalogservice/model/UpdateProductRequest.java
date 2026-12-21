package com.ecommerce.catalogservice.model;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** PUT /products/{id}: details and price. Stock has its own endpoint. */
public record UpdateProductRequest(
        @NotBlank @Size(max = 255) String title,
        @Size(max = 5000) String description,
        @NotBlank @Size(max = 100) String category,
        @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal price,
        @NotNull Boolean active) {
}
