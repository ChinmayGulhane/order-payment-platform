package com.example.shop.messaging;

import java.util.UUID;

/** The customer can pay now. */
public record PaymentReady(UUID orderId) {
}
