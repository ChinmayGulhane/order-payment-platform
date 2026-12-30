package com.example.shop.order.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.order.application.CatalogUnavailableException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InventoryCatalogTest {

    private static final UUID ID = UUID.randomUUID();

    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile long delayMillis;
    private HttpServer server;
    private InventoryCatalog catalog;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/products", exchange -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "[{\"id\":\"%s\",\"sku\":\"A\",\"name\":\"B\",\"priceMinor\":5,\"currency\":\"INR\"}]"
                    .formatted(ID).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        catalog = new InventoryCatalog("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsPrices() {
        assertThat(catalog.find(Set.of(ID)).get(ID).priceMinor()).isEqualTo(5);
    }

    @Test
    void stopsCallingAfterFiveFailures() {
        status = 500;
        for (int i = 0; i < 8; i++) assertUnavailable();
        assertThat(calls).hasValue(5);
    }

    @Test
    void givesUpOnASlowAnswer() {
        delayMillis = 3000;
        long start = System.nanoTime();
        assertUnavailable();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2900));
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> catalog.find(Set.of(ID))).isInstanceOf(CatalogUnavailableException.class);
    }
}
