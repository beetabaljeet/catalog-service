package com.ecommerce.catalogservice.cache;

import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Redis caches that keep guest browsing off Catalog DB: product:{id} holds the product as JSON and
 * stock:{id} holds the available count. Redis is only a cache: every method swallows Redis errors, and callers then
 * read Catalog DB. Entries are refreshed after each database commit that changes an item.
 */
@Component
public class CatalogCache {

    private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);

    /** Stock cache value for an inactive item. */
    public static final int NOT_SOLD = -1;

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final AppProperties.Cache settings;

    public CatalogCache(StringRedisTemplate redis, ObjectMapper objectMapper, AppProperties properties) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.settings = properties.cache();
    }

    static String productKey(String id) {
        return "product:" + id;
    }

    static String stockKey(String id) {
        return "stock:" + id;
    }

    public Optional<ProductResponse> getProduct(String id) {
        try {
            String json = redis.opsForValue().get(productKey(id));
            return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json, ProductResponse.class));
        } catch (JsonProcessingException e) {
            log.warn("Ignoring unreadable cache entry for product {}", id);
            evictProduct(id);
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Redis unavailable, reading product {} from the database: {}", id, e.getMessage());
            return Optional.empty();
        }
    }

    public void putProduct(ProductResponse product) {
        try {
            redis.opsForValue().set(productKey(product.id()), objectMapper.writeValueAsString(product),
                    settings.productTtl());
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("Could not cache product {}: {}", product.id(), e.getMessage());
        }
    }

    public void evictProduct(String id) {
        try {
            redis.delete(productKey(id));
        } catch (RuntimeException e) {
            log.warn("Could not remove product {} from the cache: {}", id, e.getMessage());
        }
    }

    /** Cached stock counts for the ids found ({@link #NOT_SOLD} for inactive items); misses are left out. */
    public Map<String, Integer> getStock(List<String> ids) {
        Map<String, Integer> found = new HashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        try {
            List<String> keys = new ArrayList<>(ids.size());
            ids.forEach(id -> keys.add(stockKey(id)));
            List<String> values = redis.opsForValue().multiGet(keys);
            if (values == null) {
                return found;
            }
            for (int i = 0; i < ids.size(); i++) {
                String value = values.get(i);
                if (value != null) {
                    try {
                        found.put(ids.get(i), Integer.parseInt(value));
                    } catch (NumberFormatException e) {
                        log.warn("Ignoring unreadable stock cache entry for {}", ids.get(i));
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Redis unavailable, reading stock from the database: {}", e.getMessage());
        }
        return found;
    }

    /** Cached stock counts; an item that isn't sold any more is cached as {@link #NOT_SOLD}. */
    public void putStock(String id, int available, boolean active) {
        try {
            redis.opsForValue().set(stockKey(id), Integer.toString(active ? available : NOT_SOLD), settings.stockTtl());
        } catch (RuntimeException e) {
            log.warn("Could not cache stock of {}: {}", id, e.getMessage());
        }
    }
}
