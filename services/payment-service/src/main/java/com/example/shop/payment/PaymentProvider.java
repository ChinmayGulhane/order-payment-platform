package com.example.shop.payment;

import java.util.UUID;

/** The company that moves the money. Any exception means "outcome unknown", and the caller tries again. */
interface PaymentProvider {

    String name();

    /** Safe to repeat: the same payment ID always gives the same provider payment. */
    Created create(UUID paymentId, UUID orderId, long amountMinor, String currency);

    /** The provider decides who wins if the customer pays at the same moment. */
    Outcome cancel(String providerRef);

    record Created(String providerRef, String clientSecret) {
    }

    enum Outcome { CANCELLED, SUCCEEDED }
}
