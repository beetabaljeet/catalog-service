package com.ecommerce.catalogservice.messaging;

/** An incoming event that can never be processed (bad JSON, missing ids). Goes straight to the DLT. */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
