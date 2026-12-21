package com.ecommerce.catalogservice.search;

import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.List;

/**
 * The OpenSearch index behind GET /products and /search, spoken to over its REST API.
 * Catalog DB stays the source of truth: the index is updated after each commit that changes an item, and
 * {@link #rebuild} can fill it again from the database at any time.
 */
@Component
public class ProductSearchIndex {

    private static final Logger log = LoggerFactory.getLogger(ProductSearchIndex.class);

    private final RestClient client;
    private final ObjectMapper objectMapper;
    private final AppProperties.Search settings;

    public ProductSearchIndex(@Qualifier("searchRestClient") RestClient client, ObjectMapper objectMapper,
                              AppProperties properties) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.settings = properties.search();
    }

    public boolean enabled() {
        return settings.enabled();
    }

    /** Creates the index with its mapping if it doesn't exist. Returns true if it was created just now. */
    public boolean createIndexIfMissing() {
        requireEnabled();
        try {
            HttpStatusCode status = client.head().uri("/{index}", settings.index())
                    .exchange((request, response) -> response.getStatusCode());
            if (status.is2xxSuccessful()) {
                return false;
            }
            client.put().uri("/{index}", settings.index())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapping())
                    .retrieve().toBodilessEntity();
            log.info("Created OpenSearch index {}", settings.index());
            return true;
        } catch (HttpClientErrorException e) {
            if (e.getResponseBodyAsString().contains("resource_already_exists_exception")) {
                return false; // another pod created it at the same moment
            }
            throw new SearchUnavailableException("Could not create the search index: " + e.getMessage(), e);
        } catch (RestClientException e) {
            throw new SearchUnavailableException("Could not create the search index: " + e.getMessage(), e);
        }
    }

    public void upsert(ProductResponse product) {
        requireEnabled();
        try {
            client.put().uri("/{index}/_doc/{id}", settings.index(), product.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body((JsonNode) objectMapper.valueToTree(product))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            throw new SearchUnavailableException("Could not index product " + product.id() + ": " + e.getMessage(), e);
        }
    }

    /** Writes many products in one bulk request. */
    public void upsertAll(List<ProductResponse> products) {
        requireEnabled();
        if (products.isEmpty()) {
            return;
        }
        StringBuilder body = new StringBuilder();
        for (ProductResponse product : products) {
            ObjectNode action = objectMapper.createObjectNode();
            action.putObject("index").put("_index", settings.index()).put("_id", product.id());
            body.append(action).append('\n').append(objectMapper.valueToTree(product).toString()).append('\n');
        }
        try {
            JsonNode result = client.post().uri("/_bulk")
                    .contentType(MediaType.parseMediaType("application/x-ndjson"))
                    .body(body.toString())
                    .retrieve().body(JsonNode.class);
            if (result != null && result.path("errors").asBoolean(false)) {
                throw new SearchUnavailableException("Some products could not be indexed", null);
            }
        } catch (RestClientException e) {
            throw new SearchUnavailableException("Bulk indexing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Active products matching the words in title, description or category (all products when query is blank),
     * optionally in one category, best match first.
     */
    public PageResponse<ProductResponse> search(String query, String category, int page, int size) {
        requireEnabled();
        ObjectNode request = objectMapper.createObjectNode();
        request.put("from", page * size);
        request.put("size", size);
        request.put("track_total_hits", true);
        ObjectNode bool = request.putObject("query").putObject("bool");
        if (query != null && !query.isBlank()) {
            ObjectNode multiMatch = bool.putArray("must").addObject().putObject("multi_match");
            multiMatch.put("query", query);
            multiMatch.putArray("fields").add("title^3").add("category^2").add("description");
            multiMatch.put("fuzziness", "AUTO");
        } else {
            bool.putArray("must").addObject().putObject("match_all");
        }
        ArrayNode filter = bool.putArray("filter");
        filter.addObject().putObject("term").put("active", true);
        if (category != null && !category.isBlank()) {
            filter.addObject().putObject("term").put("category", category.toLowerCase());
        }
        if (query == null || query.isBlank()) {
            request.putArray("sort").addObject().put("title.raw", "asc");
        }
        try {
            JsonNode result = client.post().uri("/{index}/_search", settings.index())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve().body(JsonNode.class);
            if (result == null) {
                throw new SearchUnavailableException("Empty answer from the search index", null);
            }
            List<ProductResponse> products = new ArrayList<>();
            for (JsonNode hit : result.path("hits").path("hits")) {
                products.add(objectMapper.treeToValue(hit.path("_source"), ProductResponse.class));
            }
            long total = result.path("hits").path("total").path("value").asLong(products.size());
            return PageResponse.of(products, page, size, total);
        } catch (RestClientException | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new SearchUnavailableException("Search failed: " + e.getMessage(), e);
        }
    }

    private void requireEnabled() {
        if (!settings.enabled()) {
            throw new SearchUnavailableException("Search is turned off (app.search.enabled=false)", null);
        }
    }

    /** title is full text with a keyword copy for sorting; category is a lowercase keyword for exact filters. */
    private ObjectNode mapping() {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode analysis = root.putObject("settings").putObject("analysis");
        analysis.putObject("normalizer").putObject("lowercase")
                .put("type", "custom").putArray("filter").add("lowercase");
        ObjectNode props = root.putObject("mappings").putObject("properties");
        props.putObject("id").put("type", "keyword");
        ObjectNode title = props.putObject("title");
        title.put("type", "text");
        title.putObject("fields").putObject("raw").put("type", "keyword").put("normalizer", "lowercase");
        props.putObject("description").put("type", "text");
        props.putObject("category").put("type", "keyword").put("normalizer", "lowercase");
        props.putObject("price").put("type", "scaled_float").put("scaling_factor", 100);
        props.putObject("active").put("type", "boolean");
        props.putObject("version").put("type", "long");
        return root;
    }
}
