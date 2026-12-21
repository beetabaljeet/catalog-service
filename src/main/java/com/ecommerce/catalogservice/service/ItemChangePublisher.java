package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.cache.CatalogCache;
import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.outbox.OutboxWriter;
import com.ecommerce.catalogservice.search.ProductSearchIndex;
import com.ecommerce.catalogservice.search.SearchUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;

/**
 * Tells everyone else that items changed. Inside the caller's transaction it writes item.updated to the outbox;
 * after the commit it refreshes the Redis product and stock caches and the OpenSearch index. A cache or index
 * that can't be reached is logged and skipped: Catalog DB already has the change, and the next change or a rebuild
 * of the index catches up.
 */
@Component
public class ItemChangePublisher {

    private static final Logger log = LoggerFactory.getLogger(ItemChangePublisher.class);

    private final OutboxWriter outbox;
    private final CatalogCache cache;
    private final ProductSearchIndex searchIndex;
    private final AppProperties properties;

    public ItemChangePublisher(OutboxWriter outbox, CatalogCache cache, ProductSearchIndex searchIndex,
                               AppProperties properties) {
        this.outbox = outbox;
        this.cache = cache;
        this.searchIndex = searchIndex;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void itemsChanged(Collection<CatalogItem> items) {
        List<CatalogEvents.ItemUpdated> updates = items.stream().map(CatalogEvents.ItemUpdated::of).toList();
        List<ProductResponse> products = items.stream().map(ProductResponse::from).toList();
        for (CatalogEvents.ItemUpdated update : updates) {
            outbox.add(properties.topics().itemUpdated(), CatalogEvents.ITEM_UPDATED, update.catalogItemId(), update);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                refreshReadModels(updates, products);
            }
        });
    }

    void refreshReadModels(List<CatalogEvents.ItemUpdated> updates, List<ProductResponse> products) {
        for (CatalogEvents.ItemUpdated update : updates) {
            cache.putStock(update.catalogItemId(), update.availableQuantity(), update.active());
        }
        for (ProductResponse product : products) {
            cache.putProduct(product);
            if (searchIndex.enabled()) {
                try {
                    searchIndex.upsert(product);
                } catch (SearchUnavailableException e) {
                    log.warn("Search index not updated for {}: {}", product.id(), e.getMessage());
                }
            }
        }
    }
}
