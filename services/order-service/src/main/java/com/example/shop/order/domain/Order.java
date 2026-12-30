package com.example.shop.order.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code reservedUntil} is null until inventory confirms the stock. */
public record Order(UUID id, UUID customerId, OrderStatus status, String currency,
                    long subtotalMinor, long taxMinor, Instant createdAt, Instant reservedUntil,
                    List<OrderItem> items) {

    private static final BigDecimal BASIS_POINTS = BigDecimal.valueOf(10_000);

    public Order {
        items = List.copyOf(items);
    }

    /** Tax is rounded once, on the subtotal. Rounding each line could give a different total. */
    public static Order place(UUID id, UUID customerId, String currency, List<OrderItem> items,
                              int taxBasisPoints, Instant now) {
        if (items.isEmpty()) throw new IllegalArgumentException("An order needs at least one item");
        long subtotal = items.stream().mapToLong(OrderItem::lineTotalMinor).reduce(0, Math::addExact);
        long tax = BigDecimal.valueOf(subtotal)
                .multiply(BigDecimal.valueOf(taxBasisPoints))
                .divide(BASIS_POINTS, 0, RoundingMode.HALF_UP)
                .longValueExact();
        return new Order(id, customerId, OrderStatus.PENDING, currency, subtotal, tax, now, null, items);
    }

    public Order withItems(List<OrderItem> newItems) {
        return new Order(id, customerId, status, currency, subtotalMinor, taxMinor, createdAt, reservedUntil,
                newItems);
    }

    public long totalMinor() {
        return Math.addExact(subtotalMinor, taxMinor);
    }
}
