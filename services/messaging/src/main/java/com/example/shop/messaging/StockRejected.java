package com.example.shop.messaging;

import java.util.List;
import java.util.UUID;

/** Nothing was held, because at least one product was short. */
public record StockRejected(UUID orderId, List<UUID> unavailableProductIds) {
}
