package com.example.shop.order.application;

/** A request we understood but refuse. The message is safe to show to the caller. */
public class OrderException extends RuntimeException {

    public enum Reason { NOT_FOUND, UNKNOWN_PRODUCT, MIXED_CURRENCIES, IDEMPOTENCY_KEY_REUSED }

    private final Reason reason;

    public OrderException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
