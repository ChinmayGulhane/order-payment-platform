package com.example.shop.order.domain;

import java.util.UUID;

/** Prices are integer minor units, for example paise or cents. */
public record OrderItem(UUID productId, String sku, String name, long unitPriceMinor, int quantity) {

    public OrderItem {
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");
        if (unitPriceMinor < 0) throw new IllegalArgumentException("Price cannot be negative");
    }

    public long lineTotalMinor() {
        return Math.multiplyExact(unitPriceMinor, (long) quantity);
    }
}
