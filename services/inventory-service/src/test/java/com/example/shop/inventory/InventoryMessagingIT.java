package com.example.shop.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.shop.testsupport.TestKafka;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"spring.kafka.listener.auto-startup=true", "shop.outbox.delay=PT0.2S"})
class InventoryMessagingIT extends InventoryTestBase {

    private static final TestKafka KAFKA = new TestKafka();
    private static final String COMMANDS = "inventory.commands";
    private static final String EVENTS = "inventory.events";

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        KAFKA.start();
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
    }

    @AfterAll
    static void stopKafka() {
        KAFKA.stop();
    }

    @Test
    void answersEachDistinctCommandOnce() {
        var product = product(3);
        var order = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var next = UUID.randomUUID();

        KAFKA.send(COMMANDS, order, eventId, "ReserveStock", command(order, product, 2));
        KAFKA.send(COMMANDS, order, eventId, "ReserveStock", command(order, product, 2));
        // Keyed like the first order, so it is handled after both copies. Only one item is left.
        KAFKA.send(COMMANDS, order, UUID.randomUUID(), "ReserveStock", command(next, product, 2));

        assertThat(KAFKA.read(EVENTS, next, 1)).singleElement()
                .satisfies(event -> assertThat(TestKafka.type(event)).isEqualTo("StockRejected"));
        assertThat(KAFKA.read(EVENTS, order, 1)).singleElement()
                .satisfies(event -> assertThat(TestKafka.type(event)).isEqualTo("StockReserved"));
        assertThat(reserved(product)).isEqualTo(2);
        assertThat(count("reservations WHERE order_id = ?", order)).isEqualTo(1);
    }

    @Test
    void setsAsideUnknownCommands() {
        var key = UUID.randomUUID();
        KAFKA.send(COMMANDS, key, UUID.randomUUID(), "LaunchRocket", "{}");
        assertThat(KAFKA.read(COMMANDS + "-dlt", key, 1)).hasSize(1);
    }

    private static String command(UUID order, UUID product, int quantity) {
        return "{\"orderId\":\"%s\",\"lines\":[{\"productId\":\"%s\",\"quantity\":%d}]}"
                .formatted(order, product, quantity);
    }
}
