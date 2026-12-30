package com.example.shop.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderTest {

    @ParameterizedTest
    @CsvSource({
            // price, quantity, tax rate, subtotal, tax
            "49900, 2, 1800, 99800, 17964",
            "25,    1, 1800, 25,    5",   // 4.5 rounds up
            "24,    1, 1800, 24,    4",   // 4.32 rounds down
            "100,   1, 0,    100,   0"
    })
    void calculatesTotals(long price, int quantity, int rate, long subtotal, long tax) {
        var order = place(rate, item(price, quantity));

        assertThat(order.subtotalMinor()).isEqualTo(subtotal);
        assertThat(order.taxMinor()).isEqualTo(tax);
        assertThat(order.totalMinor()).isEqualTo(subtotal + tax);
        assertThat(order.status()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void roundsTaxOnceForTheWholeOrder() {
        // Per line this would be 5 + 5 = 10. On the subtotal of 50 it is exactly 9.
        assertThat(place(1800, item(25, 1), item(25, 1)).taxMinor()).isEqualTo(9);
    }

    @Test
    void overflowFailsInsteadOfWrappingToANegativeTotal() {
        assertThatThrownBy(() -> place(0, item(Long.MAX_VALUE, 2))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void rejectsEmptyOrdersAndBadQuantities() {
        assertThatThrownBy(() -> place(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Order place(int rate, OrderItem... items) {
        return Order.place(UUID.randomUUID(), UUID.randomUUID(), "INR", List.of(items), rate, Instant.EPOCH);
    }

    private static OrderItem item(long price, int quantity) {
        return new OrderItem(UUID.randomUUID(), "SKU", "Name", price, quantity);
    }
}
