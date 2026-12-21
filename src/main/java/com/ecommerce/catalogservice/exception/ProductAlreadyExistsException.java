package com.ecommerce.catalogservice.exception;

public class ProductAlreadyExistsException extends RuntimeException {

    public ProductAlreadyExistsException(String id) {
        super("Product " + id + " already exists");
    }
}
