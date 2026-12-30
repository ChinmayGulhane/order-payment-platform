package com.example.shop.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.messaging.ReserveStock;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

class StockReservationsIT extends InventoryTestBase {

    @Autowired
    StockReservations reservations;

    @LocalServerPort
    int port;

    @Test
    void fiftyBuyersCannotTakeMoreThanTenItems() throws Exception {
        var product = product(10);
        var orders = new ArrayList<UUID>();
        var work = new ArrayList<Callable<Void>>();
        for (int i = 0; i < 50; i++) {
            var order = UUID.randomUUID();
            orders.add(order);
            work.add(() -> reserve(UUID.randomUUID(), order, line(product, 1)));
        }

        runAll(work);

        assertThat(reserved(product)).isEqualTo(10);
        assertThat(orders).filteredOn(order -> replies(order, "StockReserved") == 1).hasSize(10);
        assertThat(orders).filteredOn(order -> replies(order, "StockRejected") == 1).hasSize(40);
    }

    @Test
    @Timeout(30)
    void ordersListingTheSameProductsInOppositeOrderDoNotDeadlock() throws Exception {
        var a = product(1000);
        var b = product(1000);
        var work = new ArrayList<Callable<Void>>();
        for (int i = 0; i < 50; i++) {
            work.add(() -> reserve(UUID.randomUUID(), UUID.randomUUID(), line(a, 1), line(b, 1)));
            work.add(() -> reserve(UUID.randomUUID(), UUID.randomUUID(), line(b, 1), line(a, 1)));
        }

        runAll(work);

        assertThat(reserved(a)).isEqualTo(100);
        assertThat(reserved(b)).isEqualTo(100);
    }

    @Test
    void holdsNothingWhenOneLineIsShort() {
        var plenty = product(5);
        var short_ = product(1);
        var unknown = UUID.randomUUID();
        var order = UUID.randomUUID();

        reserve(UUID.randomUUID(), order, line(plenty, 1), line(short_, 2), line(unknown, 1));

        assertThat(reserved(plenty)).isZero();
        assertThat(count("reservations WHERE order_id = ?", order)).isZero();
        assertThat(jdbc.queryForObject("SELECT payload FROM outbox_events WHERE message_key = ?", String.class,
                order.toString())).contains(short_.toString(), unknown.toString()).doesNotContain(plenty.toString());
    }

    @Test
    void aRepeatedCommandReservesOnce() {
        var product = product(5);
        var order = UUID.randomUUID();
        var eventId = UUID.randomUUID();

        reserve(eventId, order, line(product, 2));
        reserve(eventId, order, line(product, 2));

        assertThat(reserved(product)).isEqualTo(2);
        assertThat(replies(order, "StockReserved")).isEqualTo(1);
    }

    @Test
    void aFailedCommandCanBeRetried() {
        var product = product(5);
        var order = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        reserve(UUID.randomUUID(), order, line(product, 1));

        // A second reservation for one order breaks a unique constraint after the inbox entry is written.
        assertThatThrownBy(() -> reserve(eventId, order, line(product, 1)));

        assertThat(count("processed_messages WHERE event_id = ?", eventId)).isZero();
        assertThat(reserved(product)).isEqualTo(1);
    }

    @Test
    void theDatabaseItselfRefusesToOversell() {
        var product = product(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE stock SET reserved = 2 WHERE product_id = ?", product))
                .hasMessageContaining("stock_never_oversold");
    }

    @Test
    void publicListHidesStockCountsAndInternalPricesAreBounded() throws Exception {
        var product = product(7);

        assertThat(get("/api/v1/products").body())
                .contains(product.toString(), "\"price\":10.50", "\"inStock\":true").doesNotContain("onHand", "reserved");
        assertThat(get("/internal/products?ids=" + product + "," + UUID.randomUUID()).body())
                .contains(product.toString(), "\"priceMinor\":1050");
        var tooMany = String.join(",", java.util.Collections.nCopies(51, "").stream()
                .map(x -> UUID.randomUUID().toString()).toList());
        assertThat(get("/internal/products?ids=" + tooMany).statusCode()).isEqualTo(400);
    }

    @Test
    void aPaidReservationLeavesTheShelfOnce() {
        var product = product(5);
        var order = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        reserve(UUID.randomUUID(), order, line(product, 2));

        reservations.commit(eventId, order);
        reservations.commit(eventId, order);

        assertThat(onHand(product)).isEqualTo(3);
        assertThat(reserved(product)).isZero();
        // A release after the sale would give away stock twice.
        assertThatThrownBy(() -> reservations.release(UUID.randomUUID(), order)).hasMessageContaining("holds no stock");
        assertThat(onHand(product)).isEqualTo(3);
    }

    @Test
    void aReleasedReservationCanBeSoldAgain() {
        var product = product(1);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        reserve(UUID.randomUUID(), first, line(product, 1));
        reservations.release(UUID.randomUUID(), first);
        reserve(UUID.randomUUID(), second, line(product, 1));

        assertThat(replies(second, "StockReserved")).isEqualTo(1);
        assertThat(onHand(product)).isEqualTo(1);
    }

    private int onHand(UUID product) {
        return jdbc.queryForObject("SELECT on_hand FROM stock WHERE product_id = ?", Integer.class, product);
    }

    private Void reserve(UUID eventId, UUID order, ReserveStock.Line... lines) {
        reservations.reserve(eventId, new ReserveStock(order, Arrays.asList(lines)));
        return null;
    }

    private static ReserveStock.Line line(UUID product, int quantity) {
        return new ReserveStock.Line(product, quantity);
    }

    private int replies(UUID order, String type) {
        return count("outbox_events WHERE message_key = ? AND type = ?", order.toString(), type);
    }

    /** Eight threads: enough contention, without exhausting the ten database connections. */
    private static void runAll(List<Callable<Void>> work) throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            for (var result : executor.invokeAll(work)) result.get();
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
