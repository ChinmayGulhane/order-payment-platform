package com.example.shop.order.application;

import com.example.shop.order.application.OrderException.Reason;
import com.example.shop.order.application.OrderRepository.StoredKey;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OrderService {

    private final OrderRepository orders;
    private final ProductCatalog catalog;
    private final Clock clock;
    private final int taxBasisPoints;

    public OrderService(OrderRepository orders, ProductCatalog catalog, Clock clock,
                        @Value("${shop.tax-basis-points}") int taxBasisPoints) {
        this.orders = orders;
        this.catalog = catalog;
        this.clock = clock;
        this.taxBasisPoints = taxBasisPoints;
    }

    public record Placed(Order order, boolean replayed) {
    }

    public record Page(List<Order> orders, boolean hasNext) {
    }

    public Placed place(UUID customerId, String key, List<OrderLine> lines) {
        String hash = hash(lines);

        // A replay must work even if a price changed or the catalogue is down.
        var existing = orders.findKey(customerId, key);
        if (existing.isPresent()) return replay(customerId, hash, existing.get());

        // The price lookup stays outside the transaction: it becomes a network call in phase 2.
        Order order = price(customerId, lines);

        // The check above can race. The unique key inside createOnce decides the winner.
        return orders.createOnce(order, key, hash)
                .map(winner -> replay(customerId, hash, winner))
                .orElseGet(() -> new Placed(order, false));
    }

    public Order get(UUID orderId, UUID customerId) {
        return orders.find(orderId, customerId)
                .orElseThrow(() -> new OrderException(Reason.NOT_FOUND, "Order not found"));
    }

    public Page list(UUID customerId, int page, int size) {
        return page(orders.list(customerId, size + 1, (long) page * size), size);
    }

    /** The caller must have checked that the user is staff. */
    public Page listAll(int page, int size) {
        return page(orders.listAll(size + 1, (long) page * size), size);
    }

    /** One extra row tells us whether another page exists, without a COUNT. */
    private static Page page(List<Order> found, int size) {
        return new Page(found.stream().limit(size).toList(), found.size() > size);
    }

    private Placed replay(UUID customerId, String hash, StoredKey stored) {
        if (!stored.requestHash().equals(hash)) {
            throw new OrderException(Reason.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different order");
        }
        return new Placed(get(stored.orderId(), customerId), true);
    }

    private Order price(UUID customerId, List<OrderLine> lines) {
        var products = catalog.find(lines.stream().map(OrderLine::productId).collect(Collectors.toSet()));
        var items = lines.stream().map(line -> {
            var product = products.get(line.productId());
            if (product == null) {
                throw new OrderException(Reason.UNKNOWN_PRODUCT, "Product " + line.productId() + " is not available");
            }
            return new OrderItem(product.id(), product.sku(), product.name(), product.priceMinor(), line.quantity());
        }).toList();

        var currencies = products.values().stream().map(ProductCatalog.Product::currency).distinct().toList();
        if (currencies.size() > 1) {
            throw new OrderException(Reason.MIXED_CURRENCIES, "All items must use the same currency");
        }
        // PostgreSQL keeps microseconds, so drop the rest: a replay then shows the same timestamp.
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return Order.place(orders.nextId(), customerId, currencies.getFirst(), items, taxBasisPoints, now);
    }

    /** Item order does not change what is being bought, so it does not change the hash. */
    static String hash(List<OrderLine> lines) {
        String canonical = lines.stream()
                .map(line -> line.productId() + ":" + line.quantity())
                .sorted()
                .collect(Collectors.joining(","));
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
