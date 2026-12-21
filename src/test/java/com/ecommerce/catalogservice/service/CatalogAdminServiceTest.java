package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.exception.ProductAlreadyExistsException;
import com.ecommerce.catalogservice.exception.ProductNotFoundException;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.CreateProductRequest;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.model.StockUpdateRequest;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static com.ecommerce.catalogservice.TestData.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogAdminServiceTest {

    @Mock
    private CatalogItemRepository items;
    @Mock
    private ItemChangePublisher itemChanges;

    private CatalogAdminService service;

    @BeforeEach
    void setUp() {
        service = new CatalogAdminService(items, itemChanges, TestData.properties(), TestData.CLOCK);
    }

    @Test
    void createSavesAndPublishesTheNewItem() {
        when(items.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));

        service.create(new CreateProductRequest("granola", "Granola", null, "cereal", new BigDecimal("5.49"), 20, null));

        verify(itemChanges).itemsChanged(org.mockito.ArgumentMatchers.argThat(list ->
                list.size() == 1 && list.iterator().next().isActive()));
    }

    @Test
    void createRefusesAnExistingId() {
        when(items.existsById("weetabix")).thenReturn(true);

        assertThatThrownBy(() -> service.create(new CreateProductRequest("weetabix", "Weetabix", null, "cereal",
                new BigDecimal("9.98"), 1, true))).isInstanceOf(ProductAlreadyExistsException.class);
    }

    @Test
    void adjustByAddsAtomicallyAndPublishes() {
        CatalogItem after = TestData.item("weetabix", "9.98", 23);
        when(items.addStock("weetabix", 20, NOW)).thenReturn(1);
        when(items.findById("weetabix")).thenReturn(Optional.of(after));

        StockResponse stock = service.updateStock("weetabix", new StockUpdateRequest(null, 20));

        assertThat(stock).isEqualTo(new StockResponse("weetabix", 23, StockStatus.IN_STOCK));
        verify(itemChanges).itemsChanged(List.of(after));
    }

    @Test
    void stockCanNotGoBelowZeroOrBeSetBothWays() {
        when(items.addStock("weetabix", -10, NOW)).thenReturn(0);
        when(items.existsById("weetabix")).thenReturn(true);
        when(items.addStock("granola", 1, NOW)).thenReturn(0);
        when(items.existsById("granola")).thenReturn(false);

        assertThatThrownBy(() -> service.updateStock("weetabix", new StockUpdateRequest(null, -10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("below zero");
        assertThatThrownBy(() -> service.updateStock("granola", new StockUpdateRequest(null, 1)))
                .isInstanceOf(ProductNotFoundException.class);
        assertThatThrownBy(() -> service.updateStock("weetabix", new StockUpdateRequest(5, 5)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateStock("weetabix", new StockUpdateRequest(null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(itemChanges);
    }

    @Test
    void settingTheCountSavesThroughTheVersionedEntity() {
        CatalogItem item = TestData.item("weetabix", "9.98", 3);
        when(items.findById("weetabix")).thenReturn(Optional.of(item));

        assertThat(service.updateStock("weetabix", new StockUpdateRequest(50, null)).availableQuantity()).isEqualTo(50);
        verify(items).saveAndFlush(item);
    }
}
