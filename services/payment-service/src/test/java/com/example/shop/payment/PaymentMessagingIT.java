package com.example.shop.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.shop.testsupport.TestKafka;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"spring.kafka.listener.auto-startup=true", "shop.outbox.delay=PT0.2S"})
class PaymentMessagingIT extends PaymentTestBase {

    private static final TestKafka KAFKA = new TestKafka();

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
    void answersARequestAndThenACancellation() {
        var order = UUID.randomUUID();
        String json = "{\"orderId\":\"%s\",\"customerId\":\"%s\",\"amountMinor\":100,\"currency\":\"INR\"}"
                .formatted(order, UUID.randomUUID());

        KAFKA.send("payment.commands", order, UUID.randomUUID(), "RequestPayment", json);
        KAFKA.send("payment.commands", order, UUID.randomUUID(), "CancelPayment", json);

        assertThat(KAFKA.read("payment.events", order, 2)).extracting(TestKafka::type)
                .containsExactly("PaymentReady", "PaymentCancelled");
    }
}
