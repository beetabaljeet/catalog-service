package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.cache.CatalogCache;
import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.exception.ProductNotFoundException;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductDetailResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.search.ProductSearchIndex;
import com.ecommerce.catalogservice.search.SearchUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Public, read-only browsing for guests and customers. Lists and search come from OpenSearch, product pages and
 * stock from Redis, and every one of them falls back to Catalog DB when its store is off or down.
 * The stock shown here is a hint; the reservation at order time is the real check.
 */
@Service
@Transactional(readOnly = true)
public class CatalogQueryService {

    private static final Logger log = LoggerFactory.getLogger(CatalogQueryService.class);

    private final CatalogItemRepository items;
    private final CatalogCache cache;
    private final ProductSearchIndex searchIndex;
    private final AppProperties properties;

    public CatalogQueryService(CatalogItemRepository items, CatalogCache cache, ProductSearchIndex searchIndex,
                               AppProperties properties) {
        this.items = items;
        this.cache = cache;
        this.searchIndex = searchIndex;
        this.properties = properties;
    }

    /** GET /products and GET /search. A blank query lists everything, by title. */
    public PageResponse<ProductResponse> search(String query, String category, int page, int size) {
        String q = blankToNull(query);
        String cat = blankToNull(category);
        if (searchIndex.enabled()) {
            try {
                return searchIndex.search(q, cat, page, size);
            } catch (SearchUnavailableException e) {
                log.warn("Search index unavailable, using Catalog DB: {}", e.getMessage());
            }
        }
        PageRequest pageable = PageRequest.of(page, size, Sort.by("title", "id"));
        Page<CatalogItem> result;
        if (q != null) {
            result = items.searchActive(q, cat, pageable);
        } else if (cat != null) {
            result = items.findByActiveTrueAndCategoryIgnoreCase(cat, pageable);
        } else {
            result = items.findByActiveTrue(pageable);
        }
        return PageResponse.of(result.map(ProductResponse::from).getContent(), page, size, result.getTotalElements());
    }

    /** GET /products/{id}: an inactive product is not found for the public API. */
    public ProductDetailResponse product(String id) {
        ProductResponse product = cache.getProduct(id).orElseGet(() -> {
            ProductResponse fromDb = items.findById(id).map(ProductResponse::from)
                    .orElseThrow(() -> new ProductNotFoundException(id));
            cache.putProduct(fromDb);
            return fromDb;
        });
        if (!product.active()) {
            throw new ProductNotFoundException(id);
        }
        StockResponse stock = stock(List.of(id)).stream().findFirst()
                .orElse(new StockResponse(id, 0, StockStatus.UNAVAILABLE));
        return ProductDetailResponse.of(product, stock);
    }

    /** GET /stock?ids=a,b: unknown ids are left out of the answer. */
    public List<StockResponse> stock(List<String> requestedIds) {
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(requestedIds));
        Map<String, Integer> cached = cache.getStock(ids);
        List<String> missing = ids.stream().filter(id -> !cached.containsKey(id)).toList();
        Map<String, CatalogItem> fromDb = new HashMap<>();
        if (!missing.isEmpty()) {
            for (CatalogItem item : items.findAllById(missing)) {
                fromDb.put(item.getId(), item);
                cache.putStock(item.getId(), item.getAvailableQuantity(), item.isActive());
            }
        }
        int threshold = properties.cache().lowStockThreshold();
        List<StockResponse> result = new ArrayList<>();
        for (String id : ids) {
            Integer available = cached.get(id);
            if (available != null) {
                boolean sold = available != CatalogCache.NOT_SOLD;
                result.add(new StockResponse(id, Math.max(available, 0), StockStatus.of(available, sold, threshold)));
            } else {
                Optional.ofNullable(fromDb.get(id)).ifPresent(item -> result.add(new StockResponse(id,
                        item.isActive() ? item.getAvailableQuantity() : 0,
                        StockStatus.of(item.getAvailableQuantity(), item.isActive(), threshold))));
            }
        }
        return result;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
