package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.cache.CatalogCache;
import com.ecommerce.catalogservice.exception.ProductNotFoundException;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductDetailResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.search.ProductSearchIndex;
import com.ecommerce.catalogservice.search.SearchUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogQueryServiceTest {

    @Mock
    private CatalogItemRepository items;
    @Mock
    private CatalogCache cache;
    @Mock
    private ProductSearchIndex searchIndex;

    private CatalogQueryService service;

    @BeforeEach
    void setUp() {
        service = new CatalogQueryService(items, cache, searchIndex, TestData.properties());
    }

    @Test
    void searchIsServedByTheSearchIndex() {
        PageResponse<ProductResponse> hits = PageResponse.of(
                List.of(ProductResponse.from(TestData.item("weetabix", "9.98", 3))), 0, 20, 1);
        when(searchIndex.enabled()).thenReturn(true);
        when(searchIndex.search("wheat", "cereal", 0, 20)).thenReturn(hits);

        assertThat(service.search(" wheat ", "cereal", 0, 20)).isSameAs(hits);
        verifyNoInteractions(items);
    }

    @Test
    void searchFallsBackToCatalogDbWhenTheIndexIsDown() {
        when(searchIndex.enabled()).thenReturn(true);
        when(searchIndex.search("wheat", null, 0, 20)).thenThrow(new SearchUnavailableException("down", null));
        when(items.searchActive(any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(TestData.item("weetabix", "9.98", 3))));

        PageResponse<ProductResponse> result = service.search("wheat", "", 0, 20);

        assertThat(result.content()).extracting(ProductResponse::id).containsExactly("weetabix");
        assertThat(result.totalElements()).isEqualTo(1);
    }

    @Test
    void listingWithSearchTurnedOffReadsCatalogDb() {
        when(searchIndex.enabled()).thenReturn(false);
        when(items.findByActiveTrueAndCategoryIgnoreCase(any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(TestData.item("cornflakes", "2.52", 100))));

        assertThat(service.search(null, "cereal", 0, 20).content()).hasSize(1);
        verify(searchIndex, never()).search(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void productPageComesFromTheCacheWithItsStock() {
        when(cache.getProduct("weetabix")).thenReturn(Optional.of(ProductResponse.from(TestData.item("weetabix", "9.98", 3))));
        when(cache.getStock(List.of("weetabix"))).thenReturn(Map.of("weetabix", 3));

        ProductDetailResponse product = service.product("weetabix");

        assertThat(product.stockStatus()).isEqualTo(StockStatus.LOW_STOCK);
        assertThat(product.availableQuantity()).isEqualTo(3);
        verifyNoInteractions(items);
    }

    @Test
    void productCacheMissReadsCatalogDbAndFillsTheCache() {
        when(cache.getProduct("cornflakes")).thenReturn(Optional.empty());
        when(items.findById("cornflakes")).thenReturn(Optional.of(TestData.item("cornflakes", "2.52", 100)));
        when(cache.getStock(anyList())).thenReturn(Map.of("cornflakes", 100));

        assertThat(service.product("cornflakes").stockStatus()).isEqualTo(StockStatus.IN_STOCK);
        verify(cache).putProduct(any());
    }

    @Test
    void unknownOrInactiveProductIsNotFound() {
        when(cache.getProduct("granola")).thenReturn(Optional.empty());
        when(items.findById("granola")).thenReturn(Optional.empty());
        when(cache.getProduct("frosties")).thenReturn(Optional.of(ProductResponse.from(TestData.inactiveItem("frosties", "4.99", 5))));

        assertThatThrownBy(() -> service.product("granola")).isInstanceOf(ProductNotFoundException.class);
        assertThatThrownBy(() -> service.product("frosties")).isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void stockMixesCacheHitsAndDatabaseReadsAndLeavesOutUnknownIds() {
        when(cache.getStock(List.of("weetabix", "cornflakes", "frosties", "granola")))
                .thenReturn(Map.of("weetabix", 0, "frosties", CatalogCache.NOT_SOLD));
        when(items.findAllById(List.of("cornflakes", "granola"))).thenReturn(List.of(TestData.item("cornflakes", "2.52", 40)));

        List<StockResponse> stock = service.stock(List.of("weetabix", "cornflakes", "weetabix", "frosties", "granola"));

        assertThat(stock).containsExactly(
                new StockResponse("weetabix", 0, StockStatus.OUT_OF_STOCK),
                new StockResponse("cornflakes", 40, StockStatus.IN_STOCK),
                new StockResponse("frosties", 0, StockStatus.UNAVAILABLE));
        verify(cache).putStock("cornflakes", 40, true);
    }
}
