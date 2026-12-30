package com.example.shop.messaging;

import java.util.UUID;

/** The money has been taken. Final. */
public record PaymentSucceeded(UUID orderId) {
}
