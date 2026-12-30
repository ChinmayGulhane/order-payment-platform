package com.example.shop.messaging;

import java.util.UUID;

/** Command from Order to Inventory. The order is off, so its stock is for sale again. */
public record ReleaseReservation(UUID orderId) {
}
