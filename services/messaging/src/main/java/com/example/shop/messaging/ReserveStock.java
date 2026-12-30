package com.example.shop.messaging;

import java.util.List;
import java.util.UUID;

/** Command from Order to Inventory. */
public record ReserveStock(UUID orderId, List<Line> lines) {

    public record Line(UUID productId, int quantity) {
    }
}
