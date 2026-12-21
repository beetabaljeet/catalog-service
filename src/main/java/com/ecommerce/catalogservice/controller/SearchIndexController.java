package com.ecommerce.catalogservice.controller;

import com.ecommerce.catalogservice.search.SearchUnavailableException;
import com.ecommerce.catalogservice.service.SearchIndexInitializer;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Admin: fill the OpenSearch index again from Catalog DB. */
@RestController
public class SearchIndexController {

    private final SearchIndexInitializer initializer;

    public SearchIndexController(SearchIndexInitializer initializer) {
        this.initializer = initializer;
    }

    @PostMapping("/admin/search-index/rebuild")
    public Map<String, Long> rebuild() {
        return Map.of("indexed", initializer.rebuild());
    }

    @ExceptionHandler(SearchUnavailableException.class)
    ProblemDetail unavailable(SearchUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
