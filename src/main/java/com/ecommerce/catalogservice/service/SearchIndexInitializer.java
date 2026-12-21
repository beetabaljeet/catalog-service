package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.search.ProductSearchIndex;
import com.ecommerce.catalogservice.search.SearchUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes sure the OpenSearch index exists when a pod starts, and fills it from Catalog DB when it was just created.
 * {@link #rebuild()} does the same on demand (POST /admin/search-index/rebuild), for example after OpenSearch
 * was down and missed some updates.
 */
@Component
public class SearchIndexInitializer {

    private static final Logger log = LoggerFactory.getLogger(SearchIndexInitializer.class);
    private static final int BATCH = 500;

    private final ProductSearchIndex searchIndex;
    private final CatalogItemRepository items;

    public SearchIndexInitializer(ProductSearchIndex searchIndex, CatalogItemRepository items) {
        this.searchIndex = searchIndex;
        this.items = items;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (!searchIndex.enabled()) {
            log.info("Search index is off; GET /products and /search read Catalog DB");
            return;
        }
        try {
            if (searchIndex.createIndexIfMissing()) {
                rebuild();
            }
        } catch (SearchUnavailableException e) {
            log.warn("Search index not ready, reads fall back to Catalog DB until it is: {}", e.getMessage());
        }
    }

    /** Writes every item from Catalog DB to the index, in batches. Returns how many were written. */
    @Transactional(readOnly = true)
    public long rebuild() {
        searchIndex.createIndexIfMissing();
        long count = 0;
        int page = 0;
        Page<CatalogItem> batch;
        do {
            batch = items.findAll(PageRequest.of(page++, BATCH, Sort.by("id")));
            searchIndex.upsertAll(batch.map(ProductResponse::from).getContent());
            count += batch.getNumberOfElements();
        } while (batch.hasNext());
        log.info("Search index rebuilt with {} products", count);
        return count;
    }
}
