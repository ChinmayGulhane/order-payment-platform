package com.example.shop.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.order.application.OrderException;
import com.example.shop.order.application.OrderLine;
import com.example.shop.order.application.OrderRepository;
import com.example.shop.order.application.OrderService;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class OrderPersistenceIT extends PostgresTestBase {

    private static final List<OrderLine> ONE_MUG = List.of(new OrderLine(MUG, 1));

    @Autowired
    OrderService service;

    @Autowired
    OrderRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private final UUID customer = UUID.randomUUID();

    @Test
    void fiftyConcurrentIdenticalRequestsCreateOneOrder() throws Exception {
        int requests = 50;
        var start = new CountDownLatch(1);
        List<Future<OrderService.Placed>> futures = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<OrderService.Placed> request = () -> {
                start.await();
                return service.place(customer, "same-key", ONE_MUG);
            };
            for (int i = 0; i < requests; i++) futures.add(executor.submit(request));
            start.countDown();
        }

        var results = new ArrayList<OrderService.Placed>();
        for (var future : futures) results.add(future.get());

        assertThat(results).extracting(placed -> placed.order().id()).containsOnly(results.getFirst().order().id());
        assertThat(results).filteredOn(placed -> !placed.replayed()).hasSize(1);
        assertThat(count("orders", "customer_id = ?", customer)).isEqualTo(1);
        var id = results.getFirst().order().id();
        assertThat(count("order_items", "order_id = ?", id)).isEqualTo(1);
        assertThat(count("order_status_history", "order_id = ?", id)).isEqualTo(1);
        assertThat(count("audit_log", "target_id = ?", id.toString())).isEqualTo(1);
        assertThat(count("outbox_events", "message_key = ?", id.toString())).isEqualTo(1);
    }

    @Test
    void readsBackExactlyWhatWasPlaced() {
        var placed = service.place(customer, "key-12345", ONE_MUG).order();
        assertThat(service.get(placed.id(), customer)).isEqualTo(placed);
    }

    @Test
    void anotherCustomerCannotSeeTheOrder() {
        var id = service.place(customer, "key-12345", ONE_MUG).order().id();
        var stranger = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(id, stranger)).isInstanceOf(OrderException.class);
        assertThat(service.list(stranger, 0, 20).orders()).isEmpty();
    }

    @Test
    void customersCanUseTheSameKeyIndependently() {
        var first = service.place(customer, "key-12345", ONE_MUG).order().id();
        var second = service.place(UUID.randomUUID(), "key-12345", ONE_MUG);

        assertThat(second.replayed()).isFalse();
        assertThat(second.order().id()).isNotEqualTo(first);
    }

    @Test
    void anExpiredKeyCanBeUsedAgain() {
        service.place(customer, "key-12345", ONE_MUG);
        jdbc.update("UPDATE idempotency_keys SET expires_at = now() - interval '1 second' WHERE customer_id = ?",
                customer);

        assertThat(service.place(customer, "key-12345", ONE_MUG).replayed()).isFalse();
        assertThat(count("orders", "customer_id = ?", customer)).isEqualTo(2);
    }

    @Test
    void aFailedOrderReleasesItsKey() {
        // The same product twice breaks a unique constraint on the second item, after the key is claimed.
        var item = new OrderItem(MUG, "MUG-01", "Mug", 100, 1);
        var broken = Order.place(repository.nextId(), customer, "INR", List.of(item, item), 0, Instant.now());

        assertThatThrownBy(() -> repository.createOnce(broken, "key-12345", "hash"));

        assertThat(repository.findKey(customer, "key-12345")).isEmpty();
        assertThat(count("orders", "customer_id = ?", customer)).isZero();
        assertThat(count("outbox_events", "message_key = ?", broken.id().toString())).isZero();
    }

    @Test
    void pagesNewestFirst() {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 3; i++) ids.addFirst(service.place(customer, "key-0000" + i, ONE_MUG).order().id());

        var first = service.list(customer, 0, 2);
        var second = service.list(customer, 1, 2);

        assertThat(first.orders()).extracting(Order::id).containsExactly(ids.get(0), ids.get(1));
        assertThat(first.hasNext()).isTrue();
        assertThat(second.orders()).extracting(Order::id).containsExactly(ids.get(2));
        assertThat(second.hasNext()).isFalse();
    }

    @Test
    void staffSeeEveryCustomersOrders() {
        var mine = service.place(customer, "key-12345", ONE_MUG).order().id();
        var other = service.place(UUID.randomUUID(), "key-12345", ONE_MUG).order().id();

        assertThat(service.listAll(0, 2).orders()).extracting(Order::id).containsExactly(other, mine);
    }

    private int count(String table, String where, Object value) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + where, Integer.class, value);
    }
}
