package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.exception.ProductAlreadyExistsException;
import com.ecommerce.catalogservice.exception.ProductNotFoundException;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.CreateProductRequest;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.model.StockUpdateRequest;
import com.ecommerce.catalogservice.model.UpdateProductRequest;
import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/** Admin changes to items, prices and stock. Each one also sends item.updated and refreshes caches and search. */
@Service
public class CatalogAdminService {

    private final CatalogItemRepository items;
    private final ItemChangePublisher itemChanges;
    private final AppProperties properties;
    private final Clock clock;

    public CatalogAdminService(CatalogItemRepository items, ItemChangePublisher itemChanges,
                               AppProperties properties, Clock clock) {
        this.items = items;
        this.itemChanges = itemChanges;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public ProductResponse create(CreateProductRequest request) {
        if (items.existsById(request.id())) {
            throw new ProductAlreadyExistsException(request.id());
        }
        CatalogItem item = new CatalogItem(request.id(), request.title(), request.description(), request.category(),
                request.price(), request.availableQuantity(), request.active() == null || request.active(),
                clock.instant());
        item = items.saveAndFlush(item);
        itemChanges.itemsChanged(List.of(item));
        return ProductResponse.from(item);
    }

    @Transactional
    public ProductResponse update(String id, UpdateProductRequest request) {
        CatalogItem item = items.findById(id).orElseThrow(() -> new ProductNotFoundException(id));
        item.updateDetails(request.title(), request.description(), request.category(), request.price(),
                request.active(), clock.instant());
        item = items.saveAndFlush(item);
        itemChanges.itemsChanged(List.of(item));
        return ProductResponse.from(item);
    }

    @Transactional
    public StockResponse updateStock(String id, StockUpdateRequest request) {
        boolean set = request.availableQuantity() != null;
        boolean adjust = request.adjustBy() != null;
        if (set == adjust) {
            throw new IllegalArgumentException("Send either availableQuantity or adjustBy");
        }
        Instant now = clock.instant();
        if (set) {
            CatalogItem item = items.findById(id).orElseThrow(() -> new ProductNotFoundException(id));
            item.setAvailableQuantity(request.availableQuantity(), now);
            items.saveAndFlush(item);
        } else if (items.addStock(id, request.adjustBy(), now) == 0) {
            if (!items.existsById(id)) {
                throw new ProductNotFoundException(id);
            }
            throw new IllegalArgumentException("Stock of " + id + " can't go below zero");
        }
        CatalogItem item = items.findById(id).orElseThrow(() -> new ProductNotFoundException(id));
        itemChanges.itemsChanged(List.of(item));
        return new StockResponse(id, item.getAvailableQuantity(),
                StockStatus.of(item.getAvailableQuantity(), item.isActive(), properties.cache().lowStockThreshold()));
    }
}
