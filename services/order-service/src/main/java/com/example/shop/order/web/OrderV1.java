package com.example.shop.order.web;

import com.example.shop.order.application.OrderLine;
import com.example.shop.order.application.OrderService;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The published v1 JSON shapes, kept apart from the domain so either can change alone. */
final class OrderV1 {

    private OrderV1() {
    }

    record CreateRequest(@NotNull @Size(min = 1, max = 50) List<@NotNull @Valid Line> items) {

        @AssertTrue(message = "must not list the same product twice")
        boolean isWithoutDuplicates() {
            if (items == null) return true;
            var ids = items.stream().filter(Objects::nonNull).map(Line::productId).filter(Objects::nonNull).toList();
            return ids.stream().distinct().count() == ids.size();
        }

        List<OrderLine> toLines() {
            return items.stream().map(line -> new OrderLine(line.productId(), line.quantity())).toList();
        }
    }

    record Line(@NotNull UUID productId, @NotNull @Min(1) @Max(100) Integer quantity) {
    }

    record Response(UUID id, String status, String currency, BigDecimal subtotal, BigDecimal tax, BigDecimal total,
                    Instant createdAt, Instant reservedUntil, List<Item> items) {

        static Response from(Order o) {
            return new Response(o.id(), o.status().name(), o.currency(), decimal(o.subtotalMinor(), o.currency()),
                    decimal(o.taxMinor(), o.currency()), decimal(o.totalMinor(), o.currency()), o.createdAt(),
                    o.reservedUntil(), o.items().stream().map(item -> Item.from(item, o.currency())).toList());
        }
    }

    record Item(UUID productId, String sku, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {

        static Item from(OrderItem i, String currency) {
            return new Item(i.productId(), i.sku(), i.name(), decimal(i.unitPriceMinor(), currency), i.quantity(),
                    decimal(i.lineTotalMinor(), currency));
        }
    }

    record Summary(UUID id, String status, String currency, BigDecimal total, Instant createdAt) {

        static Summary from(Order o) {
            return new Summary(o.id(), o.status().name(), o.currency(), decimal(o.totalMinor(), o.currency()),
                    o.createdAt());
        }
    }

    record PageResponse(List<Summary> orders, int page, int size, boolean hasNext) {

        static PageResponse from(OrderService.Page result, int page, int size) {
            var orders = result.orders().stream().map(Summary::from).toList();
            return new PageResponse(orders, page, size, result.hasNext());
        }
    }

    private static BigDecimal decimal(long minor, String currency) {
        return BigDecimal.valueOf(minor, Currency.getInstance(currency).getDefaultFractionDigits());
    }
}
