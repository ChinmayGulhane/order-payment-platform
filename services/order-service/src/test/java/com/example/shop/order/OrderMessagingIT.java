package com.example.shop.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.shop.order.application.OrderLine;
import com.example.shop.order.application.OrderService;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderStatus;
import com.example.shop.testsupport.TestKafka;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The service starts without Kafka. The first test starts the broker, and the others then use it. */
@TestPropertySource(properties = {"spring.kafka.listener.auto-startup=true", "shop.outbox.delay=PT0.2S"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrderMessagingIT extends PostgresTestBase {

    private static final TestKafka KAFKA = new TestKafka();
    private static final String EVENTS = "inventory.events";

    @Autowired
    OrderService service;

    @Autowired
    JdbcTemplate jdbc;

    private final UUID customer = UUID.randomUUID();

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
    }

    @AfterAll
    static void stopKafka() {
        KAFKA.stop();
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    void acceptsOrdersWhileKafkaIsDownAndDeliversThemOnceItIsUp() {
        var order = place();
        assertThat(waitingMessages(order)).isEqualTo(1);

        KAFKA.start();

        await().atMost(Duration.ofSeconds(40)).until(() -> waitingMessages(order) == 0);
        var messages = KAFKA.read("inventory.commands", order.id(), 1);
        assertThat(messages).hasSize(1);
        assertThat(TestKafka.type(messages.getFirst())).isEqualTo("ReserveStock");
        assertThat(messages.getFirst().value()).contains(order.id().toString(), MUG.toString(), "\"quantity\":1");
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    void aDuplicateEventIsAppliedOnce() {
        var order = place();
        var eventId = UUID.randomUUID();
        var until = Instant.parse("2030-01-01T00:00:00Z");

        KAFKA.send(EVENTS, order.id(), eventId, "StockReserved", reserved(order, until));
        KAFKA.send(EVENTS, order.id(), eventId, "StockReserved", reserved(order, until));
        // Same key, so same partition: once this one is handled, both copies above were too.
        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockRejected", rejected(order));

        awaitStatus(order, OrderStatus.REJECTED);
        assertThat(service.get(order.id(), customer).reservedUntil()).isEqualTo(until);
        assertThat(version(order)).as("one change per distinct event").isEqualTo(2);
    }

    @Test
    @org.junit.jupiter.api.Order(3)
    void aLateReservationCannotReviveARejectedOrder() {
        var order = place();
        var next = place();

        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockRejected", rejected(order));
        awaitStatus(order, OrderStatus.REJECTED);
        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockReserved", reserved(order, Instant.now()));
        // Keyed like the late event, so it shares the partition and is handled after it.
        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockRejected", rejected(next));
        awaitStatus(next, OrderStatus.REJECTED);

        assertThat(service.get(order.id(), customer).status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(service.get(order.id(), customer).reservedUntil()).isNull();
        assertThat(jdbc.queryForList("""
                SELECT coalesce(from_status, '-') || '>' || to_status FROM order_status_history
                WHERE order_id = ? ORDER BY created_at""", String.class, order.id()))
                .containsExactly("->PENDING", "PENDING>REJECTED");
    }

    @Test
    @org.junit.jupiter.api.Order(4)
    void aMalformedEventIsSetAsideWithoutBlockingTheNext() {
        var order = place();
        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockRejected", "not json");
        KAFKA.send(EVENTS, order.id(), UUID.randomUUID(), "StockRejected", rejected(order));

        awaitStatus(order, OrderStatus.REJECTED);
        assertThat(KAFKA.read(EVENTS + "-dlt", order.id(), 1)).singleElement()
                .satisfies(message -> assertThat(message.value()).isEqualTo("not json"));
    }

    private Order place() {
        return service.place(customer, UUID.randomUUID().toString(), List.of(new OrderLine(MUG, 1))).order();
    }

    private void awaitStatus(Order order, OrderStatus status) {
        await().atMost(Duration.ofSeconds(30)).until(() -> service.get(order.id(), customer).status() == status);
    }

    private int waitingMessages(Order order) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE message_key = ?", Integer.class,
                order.id().toString());
    }

    private int version(Order order) {
        return jdbc.queryForObject("SELECT version FROM orders WHERE id = ?", Integer.class, order.id());
    }

    private static String reserved(Order order, Instant until) {
        return "{\"orderId\":\"%s\",\"expiresAt\":\"%s\"}".formatted(order.id(), until);
    }

    private static String rejected(Order order) {
        return "{\"orderId\":\"%s\",\"unavailableProductIds\":[\"%s\"]}".formatted(order.id(), MUG);
    }
}
