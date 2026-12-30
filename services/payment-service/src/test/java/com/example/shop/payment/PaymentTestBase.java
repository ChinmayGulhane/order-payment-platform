package com.example.shop.payment;

import com.example.shop.messaging.RequestPayment;
import com.example.shop.payment.Payments.Payment;
import com.example.shop.testsupport.TestLoginServer;
import com.example.shop.testsupport.TestPostgres;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real PostgreSQL, the fake provider, real signatures and tokens and, unless a subclass turns it on, no Kafka. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.listener.auto-startup=false",
        "shop.outbox.delay=PT1H",
        "shop.payment.provider=fake",
        "shop.payment.webhook-secret=" + PaymentTestBase.SECRET
})
abstract class PaymentTestBase {

    static final String SECRET = "test-webhook-secret";
    static final TestLoginServer LOGIN = new TestLoginServer(0);

    @Autowired
    Payments payments;

    @Autowired
    JdbcTemplate jdbc;

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestPostgres.register(registry, "payments", "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", LOGIN::issuer);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", LOGIN::keysUrl);
    }

    static RequestPayment command(UUID order) {
        return new RequestPayment(order, TestLoginServer.CUSTOMER, 58_882, "INR");
    }

    Payment openPayment() {
        var order = UUID.randomUUID();
        payments.request(command(order));
        return payments.byOrder(order).orElseThrow();
    }

    List<String> events(UUID order) {
        return jdbc.queryForList("SELECT type FROM outbox_events WHERE message_key = ? ORDER BY seq", String.class,
                order.toString());
    }
}
