package com.ecommerce.catalogservice.model;

public enum ReservationStatus {
    /** Stock was taken for every line of the order. */
    RESERVED,
    /** Nothing was taken: some line had too little stock or isn't sold. */
    REJECTED,
    /** The order was cancelled; the stock went back, or nothing was ever taken because the cancel came first. */
    RELEASED
}
