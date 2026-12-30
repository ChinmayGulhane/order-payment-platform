package com.example.shop.order.application;

import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {

    UUID nextId();

    Optional<StoredKey> findKey(UUID customerId, String key);

    /**
     * Claims the key, stores the order and queues its stock request, all in one transaction.
     * Returns empty if stored, or the existing claim if another request won.
     */
    Optional<StoredKey> createOnce(Order order, String key, String requestHash);

    /** Requires the owner, so a caller cannot forget the ownership check. */
    Optional<Order> find(UUID orderId, UUID customerId);

    /** Newest first, without items. */
    List<Order> list(UUID customerId, int limit, long offset);

    /** Every customer's orders, newest first, without items. For staff only. */
    List<Order> listAll(int limit, long offset);

    /** Returns false, changing nothing, if the status rules forbid the change. Needs a transaction. */
    boolean changeStatus(UUID orderId, OrderStatus target, String reason, String actor);

    /** Returns the order without items, or empty if it is no longer waiting for stock. Needs a transaction. */
    Optional<Order> recordReservation(UUID orderId, Instant until);

    /**
     * Unpaid orders whose reservation time is over, without items. Each is returned once, then again every five
     * minutes in case the answer never came. Needs a transaction.
     */
    List<Order> claimExpired(int limit);

    record StoredKey(String requestHash, UUID orderId) {
    }
}
