package com.example.shop.messaging;

import java.time.Instant;
import java.util.UUID;

/** Every line of the order is held until {@code expiresAt}. */
public record StockReserved(UUID orderId, Instant expiresAt) {
}
