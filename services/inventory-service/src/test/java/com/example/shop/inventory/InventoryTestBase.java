package com.example.shop.inventory;

import com.example.shop.testsupport.TestPostgres;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real PostgreSQL and, unless a subclass turns it on, no Kafka. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.listener.auto-startup=false",
        "shop.outbox.delay=PT1H"
})
abstract class InventoryTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Environment environment;

    private JdbcTemplate owner;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestPostgres.register(registry, "inventory", "inventory");
    }

    /** The application login may not create products, so tests do it as the schema owner. */
    @BeforeEach
    void connectAsOwner() {
        owner = new JdbcTemplate(new DriverManagerDataSource(environment.getProperty("spring.datasource.url"),
                "inventory_owner", environment.getProperty("spring.flyway.password")));
    }

    UUID product(int onHand) {
        UUID id = UUID.randomUUID();
        owner.update("INSERT INTO products (id, sku, name, price_minor, currency) VALUES (?, ?, 'Test', 1050, 'INR')",
                id, id.toString());
        owner.update("INSERT INTO stock (product_id, on_hand) VALUES (?, ?)", id, onHand);
        return id;
    }

    int reserved(UUID product) {
        return jdbc.queryForObject("SELECT reserved FROM stock WHERE product_id = ?", Integer.class, product);
    }

    int count(String sql, Object... values) {
        return jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, values);
    }
}
