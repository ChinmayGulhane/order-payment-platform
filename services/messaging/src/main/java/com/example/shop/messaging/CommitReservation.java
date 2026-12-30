package com.example.shop.messaging;

import java.util.UUID;

/** Command from Order to Inventory. The order is paid, so its stock leaves the shelf. */
public record CommitReservation(UUID orderId) {
}
