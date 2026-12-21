package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.cache.CatalogCache;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.outbox.OutboxWriter;
import com.ecommerce.catalogservice.search.ProductSearchIndex;
import com.ecommerce.catalogservice.search.SearchUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemChangePublisherTest {

    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final CatalogCache cache = mock(CatalogCache.class);
    private final ProductSearchIndex searchIndex = mock(ProductSearchIndex.class);
    private final ItemChangePublisher publisher = new ItemChangePublisher(outbox, cache, searchIndex, TestData.properties());

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void writesItemUpdatedNowAndRefreshesCachesAndSearchOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        CatalogItem item = TestData.item("weetabix", "9.98", 2);

        publisher.itemsChanged(List.of(item));

        verify(outbox).add("item.updated", "ItemUpdated", "weetabix", CatalogEvents.ItemUpdated.of(item));
        verify(cache, never()).putStock(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyBoolean());

        when(searchIndex.enabled()).thenReturn(true);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(cache).putStock("weetabix", 2, true);
        verify(cache).putProduct(ProductResponse.from(item));
        verify(searchIndex).upsert(ProductResponse.from(item));
    }

    @Test
    void searchThatIsDownDoesNotStopTheCacheRefresh() {
        CatalogItem a = TestData.item("weetabix", "9.98", 2);
        CatalogItem b = TestData.item("cornflakes", "2.52", 7);
        when(searchIndex.enabled()).thenReturn(true);
        doThrow(new SearchUnavailableException("down", null)).when(searchIndex).upsert(ProductResponse.from(a));

        publisher.refreshReadModels(List.of(CatalogEvents.ItemUpdated.of(a), CatalogEvents.ItemUpdated.of(b)),
                List.of(ProductResponse.from(a), ProductResponse.from(b)));

        verify(cache).putProduct(ProductResponse.from(b));
        verify(searchIndex).upsert(ProductResponse.from(b));
    }
}
