package com.example.shop.order.persistence;

import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.ReserveStock;
import com.example.shop.messaging.Topics;
import com.example.shop.order.application.OrderRepository;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import com.example.shop.order.domain.OrderStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JdbcOrderRepository implements OrderRepository {

    private final JdbcClient jdbc;
    private final Outbox outbox;

    JdbcOrderRepository(JdbcClient jdbc, Outbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Override
    public UUID nextId() {
        return jdbc.sql("SELECT uuidv7()").query(UUID.class).single();
    }

    @Override
    public Optional<StoredKey> findKey(UUID customerId, String key) {
        return jdbc.sql("""
                        SELECT request_hash, order_id FROM idempotency_keys
                        WHERE customer_id = :customer AND key = :key AND expires_at > now()""")
                .param("customer", customerId)
                .param("key", key)
                .query((rs, row) -> new StoredKey(rs.getString("request_hash"), rs.getObject("order_id", UUID.class)))
                .optional();
    }

    @Override
    @Transactional
    public Optional<StoredKey> createOnce(Order order, String key, String requestHash) {
        // A concurrent insert of the same key waits here until the first transaction ends.
        // An expired key is taken over; a live one matches no row, so the count is 0.
        int claimed = jdbc.sql("""
                        INSERT INTO idempotency_keys (customer_id, key, request_hash, order_id, expires_at)
                        VALUES (:customer, :key, :hash, :order, now() + interval '24 hours')
                        ON CONFLICT (customer_id, key) DO UPDATE
                        SET request_hash = excluded.request_hash, order_id = excluded.order_id,
                            expires_at = excluded.expires_at
                        WHERE idempotency_keys.expires_at <= now()""")
                .param("customer", order.customerId())
                .param("key", key)
                .param("hash", requestHash)
                .param("order", order.id())
                .update();
        if (claimed == 0) {
            return Optional.of(findKey(order.customerId(), key).orElseThrow());
        }
        insert(order);
        outbox.add(Topics.INVENTORY_COMMANDS, order.id(), new ReserveStock(order.id(), order.items().stream()
                .map(item -> new ReserveStock.Line(item.productId(), item.quantity())).toList()));
        return Optional.empty();
    }

    private void insert(Order order) {
        jdbc.sql("""
                        INSERT INTO orders (id, customer_id, status, currency, subtotal_minor, tax_minor, total_minor,
                                            created_at, updated_at)
                        VALUES (:id, :customer, :status, :currency, :subtotal, :tax, :total, :now, :now)""")
                .param("id", order.id())
                .param("customer", order.customerId())
                .param("status", order.status().name())
                .param("currency", order.currency())
                .param("subtotal", order.subtotalMinor())
                .param("tax", order.taxMinor())
                .param("total", order.totalMinor())
                .param("now", order.createdAt().atOffset(ZoneOffset.UTC))
                .update();

        int lineNo = 1;
        for (OrderItem item : order.items()) {
            jdbc.sql("""
                            INSERT INTO order_items (order_id, line_no, product_id, sku, name, unit_price_minor, quantity)
                            VALUES (?, ?, ?, ?, ?, ?, ?)""")
                    .params(order.id(), lineNo++, item.productId(), item.sku(), item.name(),
                            item.unitPriceMinor(), item.quantity())
                    .update();
        }

        String actor = "customer:" + order.customerId();
        addHistory(order.id(), null, order.status(), "Order placed", actor);
        jdbc.sql("""
                        INSERT INTO audit_log (actor, action, target_type, target_id, result)
                        VALUES (?, 'ORDER_PLACED', 'order', ?, 'SUCCESS')""")
                .params(actor, order.id().toString())
                .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean changeStatus(UUID orderId, OrderStatus target, String reason, String actor) {
        // The lock stops two events from both reading the old status and both acting on it.
        var current = jdbc.sql("SELECT status FROM orders WHERE id = ? FOR UPDATE")
                .param(orderId).query(String.class).optional().map(OrderStatus::valueOf);
        if (current.isEmpty() || !current.get().canBecome(target)) return false;

        jdbc.sql("UPDATE orders SET status = ?, version = version + 1, updated_at = now() WHERE id = ?")
                .params(target.name(), orderId).update();
        addHistory(orderId, current.get(), target, reason, actor);
        return true;
    }

    private void addHistory(UUID orderId, OrderStatus from, OrderStatus to, String reason, String actor) {
        jdbc.sql("""
                        INSERT INTO order_status_history (order_id, from_status, to_status, reason, actor)
                        VALUES (?, ?, ?, ?, ?)""")
                .params(orderId, from == null ? null : from.name(), to.name(), reason, actor)
                .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Order> recordReservation(UUID orderId, Instant until) {
        return jdbc.sql("""
                        UPDATE orders SET reserved_until = ?, version = version + 1, updated_at = now()
                        WHERE id = ? AND status = 'PENDING' RETURNING *""")
                .params(until.atOffset(ZoneOffset.UTC), orderId)
                .query((rs, row) -> toOrder(rs, List.of()))
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Order> claimExpired(int limit) {
        // SKIP LOCKED lets several instances run this at once without waiting for each other.
        return jdbc.sql("""
                        UPDATE orders SET cancel_requested_at = now()
                        WHERE id IN (
                            SELECT id FROM orders
                            WHERE status IN ('PENDING', 'AWAITING_PAYMENT') AND reserved_until < now()
                              AND (cancel_requested_at IS NULL OR cancel_requested_at < now() - interval '5 minutes')
                            ORDER BY reserved_until LIMIT ? FOR UPDATE SKIP LOCKED)
                        RETURNING *""")
                .param(limit)
                .query((rs, row) -> toOrder(rs, List.of()))
                .list();
    }

    @Override
    public Optional<Order> find(UUID orderId, UUID customerId) {
        // Items load after the first query closes, so one request never holds two connections.
        var order = jdbc.sql("SELECT * FROM orders WHERE id = ? AND customer_id = ?")
                .params(orderId, customerId)
                .query((rs, row) -> toOrder(rs, List.of()))
                .optional();
        return order.map(found -> found.withItems(items(orderId)));
    }

    @Override
    public List<Order> list(UUID customerId, int limit, long offset) {
        return jdbc.sql("""
                        SELECT * FROM orders WHERE customer_id = ?
                        ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?""")
                .params(customerId, limit, offset)
                .query((rs, row) -> toOrder(rs, List.of()))
                .list();
    }

    @Override
    public List<Order> listAll(int limit, long offset) {
        return jdbc.sql("SELECT * FROM orders ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?")
                .params(limit, offset)
                .query((rs, row) -> toOrder(rs, List.of()))
                .list();
    }

    private List<OrderItem> items(UUID orderId) {
        return jdbc.sql("SELECT * FROM order_items WHERE order_id = ? ORDER BY line_no")
                .param(orderId)
                .query((rs, row) -> new OrderItem(rs.getObject("product_id", UUID.class), rs.getString("sku"),
                        rs.getString("name"), rs.getLong("unit_price_minor"), rs.getInt("quantity")))
                .list();
    }

    private static Order toOrder(ResultSet rs, List<OrderItem> items) throws SQLException {
        var reservedUntil = rs.getObject("reserved_until", OffsetDateTime.class);
        return new Order(rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class),
                OrderStatus.valueOf(rs.getString("status")), rs.getString("currency"),
                rs.getLong("subtotal_minor"), rs.getLong("tax_minor"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                reservedUntil == null ? null : reservedUntil.toInstant(), items);
    }
}
