package com.example.shop.order.application;

public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(Throwable cause) {
        super("The product catalogue is unavailable", cause);
    }
}
