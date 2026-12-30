package com.example.shop.messaging;

import java.util.UUID;

/** Command from Order to Payment. Sent once the stock is held. */
public record RequestPayment(UUID orderId, UUID customerId, long amountMinor, String currency) {
}
