package com.example.shop.inventory;

import com.example.shop.messaging.Inbox;
import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.ReserveStock;
import com.example.shop.messaging.StockRejected;
import com.example.shop.messaging.StockReserved;
import com.example.shop.messaging.Topics;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class StockReservations {

    private final JdbcClient jdbc;
    private final Inbox inbox;
    private final Outbox outbox;
    private final Duration holdTime;

    StockReservations(JdbcClient jdbc, Inbox inbox, Outbox outbox,
                      @Value("${shop.reservation-time}") Duration holdTime) {
        this.jdbc = jdbc;
        this.inbox = inbox;
        this.outbox = outbox;
        this.holdTime = holdTime;
    }

    /** All or nothing. The stock change, the inbox entry and the reply commit together. */
    @Transactional
    public void reserve(UUID eventId, ReserveStock command) {
        if (!inbox.isNew(eventId)) return;

        var unavailable = findUnavailable(command.lines());
        if (!unavailable.isEmpty()) {
            reply(command.orderId(), new StockRejected(command.orderId(), unavailable));
            return;
        }

        var expiresAt = Instant.now().plus(holdTime).truncatedTo(ChronoUnit.MICROS);
        UUID reservationId = jdbc.sql("""
                        INSERT INTO reservations (order_id, status, expires_at) VALUES (?, 'HELD', ?) RETURNING id""")
                .params(command.orderId(), expiresAt.atOffset(ZoneOffset.UTC))
                .query(UUID.class).single();
        for (var line : command.lines()) {
            jdbc.sql("UPDATE stock SET reserved = reserved + ? WHERE product_id = ?")
                    .params(line.quantity(), line.productId()).update();
            jdbc.sql("INSERT INTO reservation_items (reservation_id, product_id, quantity) VALUES (?, ?, ?)")
                    .params(reservationId, line.productId(), line.quantity()).update();
        }
        reply(command.orderId(), new StockReserved(command.orderId(), expiresAt));
    }

    /**
     * Locks the stock rows until the transaction ends, so the answer stays true while we update them.
     * Locking in product order means two orders for the same products cannot deadlock.
     */
    private List<UUID> findUnavailable(List<ReserveStock.Line> lines) {
        var free = new HashMap<UUID, Integer>();
        jdbc.sql("""
                        SELECT product_id, on_hand - reserved AS free FROM stock
                        WHERE product_id IN (:ids) ORDER BY product_id FOR UPDATE""")
                .param("ids", lines.stream().map(ReserveStock.Line::productId).toList())
                .query(rs -> {
                    free.put(rs.getObject("product_id", UUID.class), rs.getInt("free"));
                });
        return lines.stream()
                .filter(line -> free.getOrDefault(line.productId(), 0) < line.quantity())
                .map(ReserveStock.Line::productId)
                .toList();
    }

    private void reply(UUID orderId, Object event) {
        outbox.add(Topics.INVENTORY_EVENTS, orderId, event);
    }
}
