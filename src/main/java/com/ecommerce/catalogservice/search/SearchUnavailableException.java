package com.ecommerce.catalogservice.search;

/** OpenSearch is off, down or answered with an error. Callers fall back to Catalog DB. */
public class SearchUnavailableException extends RuntimeException {

    public SearchUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
