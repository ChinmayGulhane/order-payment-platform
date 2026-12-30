package com.example.shop.messaging;

import java.util.UUID;

/** Command from Order to Payment. Answered by PaymentCancelled, or by PaymentSucceeded if the customer was faster. */
public record CancelPayment(UUID orderId, UUID customerId, long amountMinor, String currency) {
}
