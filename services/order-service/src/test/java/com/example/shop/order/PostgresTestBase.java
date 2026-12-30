package com.example.shop.order;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.example.shop.order.application.ProductCatalog;
import com.example.shop.testsupport.TestPostgres;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Real PostgreSQL, a fixed catalogue and, unless a subclass turns it on, no Kafka. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.listener.auto-startup=false",
        "shop.outbox.delay=PT1H",
        "shop.unpaid-check-delay=PT1H"
})
abstract class PostgresTestBase {

    static final UUID MUG = UUID.fromString("00000000-0000-7000-8000-000000000001");

    @MockitoBean
    ProductCatalog catalog;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestPostgres.register(registry, "orders", "order");
    }

    @BeforeEach
    void stockTheCatalogue() {
        when(catalog.find(any())).thenReturn(
                Map.of(MUG, new ProductCatalog.Product(MUG, "MUG-01", "Stoneware mug", 49_900, "INR")));
    }
}
