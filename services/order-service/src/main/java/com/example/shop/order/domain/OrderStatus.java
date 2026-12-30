package com.example.shop.order.domain;

import java.util.Set;

public enum OrderStatus {
    PENDING, REJECTED, AWAITING_PAYMENT, CONFIRMED, CANCELLED, PARTIALLY_REFUNDED, REFUNDED;

    private Set<OrderStatus> next() {
        return switch (this) {
            case PENDING -> Set.of(REJECTED, AWAITING_PAYMENT, CANCELLED);
            case AWAITING_PAYMENT -> Set.of(CONFIRMED, CANCELLED);
            case CONFIRMED -> Set.of(PARTIALLY_REFUNDED, REFUNDED);
            case PARTIALLY_REFUNDED -> Set.of(REFUNDED);
            case REJECTED, CANCELLED, REFUNDED -> Set.of();
        };
    }

    public boolean canBecome(OrderStatus target) {
        return next().contains(target);
    }
}
