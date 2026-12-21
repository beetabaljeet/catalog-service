package com.ecommerce.catalogservice.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StockStatusTest {

    @Test
    void showsLowStockAtOrBelowTheThreshold() {
        assertThat(StockStatus.of(6, true, 5)).isEqualTo(StockStatus.IN_STOCK);
        assertThat(StockStatus.of(5, true, 5)).isEqualTo(StockStatus.LOW_STOCK);
        assertThat(StockStatus.of(1, true, 5)).isEqualTo(StockStatus.LOW_STOCK);
        assertThat(StockStatus.of(0, true, 5)).isEqualTo(StockStatus.OUT_OF_STOCK);
        assertThat(StockStatus.of(50, false, 5)).isEqualTo(StockStatus.UNAVAILABLE);
    }
}
