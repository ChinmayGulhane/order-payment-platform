package com.example.shop.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class OrderStatusTest {

    /** Checks all 49 pairs, so an extra transition fails as surely as a missing one. */
    @Test
    void allowsExactlyTheDesignedTransitions() {
        var allowed = Arrays.stream(OrderStatus.values())
                .flatMap(from -> Arrays.stream(OrderStatus.values())
                        .filter(from::canBecome)
                        .map(to -> from + ">" + to))
                .collect(Collectors.toSet());

        assertThat(allowed).containsExactlyInAnyOrder(
                "PENDING>REJECTED", "PENDING>AWAITING_PAYMENT", "PENDING>CANCELLED",
                "AWAITING_PAYMENT>CONFIRMED", "AWAITING_PAYMENT>CANCELLED",
                "CONFIRMED>PARTIALLY_REFUNDED", "CONFIRMED>REFUNDED",
                "PARTIALLY_REFUNDED>REFUNDED");
    }
}
