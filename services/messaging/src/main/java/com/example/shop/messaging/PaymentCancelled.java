package com.example.shop.messaging;

import java.util.UUID;

/** The provider confirmed that this payment can never succeed. Final. */
public record PaymentCancelled(UUID orderId) {
}
