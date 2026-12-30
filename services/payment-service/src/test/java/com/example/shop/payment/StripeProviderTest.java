package com.example.shop.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.payment.PaymentProvider.Outcome;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The real Stripe library against a small local stand-in, so this proves what we send, not how Stripe answers. */
class StripeProviderTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private StripeProvider provider;
    private volatile String intentStatus = "requires_payment_method";
    private volatile int cancelAnswer = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path + " "
                    + exchange.getRequestHeaders().getFirst("Idempotency-Key") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int status = path.endsWith("/cancel") ? cancelAnswer : 200;
            byte[] body = (status == 200
                    ? "{\"id\":\"pi_1\",\"object\":\"payment_intent\",\"client_secret\":\"pi_1_secret\",\"status\":\""
                            + intentStatus + "\"}"
                    : "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"too late\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        provider = new StripeProvider("sk_test_" + "local", "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void createsWithOurPaymentIdAsTheIdempotencyKey() {
        var payment = UUID.randomUUID();
        var created = provider.create(payment, UUID.randomUUID(), 58_882, "INR");

        assertThat(created.providerRef()).isEqualTo("pi_1");
        assertThat(created.clientSecret()).isEqualTo("pi_1_secret");
        assertThat(requests).singleElement().asString()
                .startsWith("POST /v1/payment_intents " + payment + " ").contains("amount=58882", "currency=inr");
    }

    @Test
    void asksForTheFinalStateWhenACancellationComesTooLate() {
        assertThat(provider.cancel("pi_1")).isEqualTo(Outcome.CANCELLED);

        cancelAnswer = 400;
        intentStatus = "succeeded";
        assertThat(provider.cancel("pi_1")).isEqualTo(Outcome.SUCCEEDED);
        intentStatus = "canceled";
        assertThat(provider.cancel("pi_1")).isEqualTo(Outcome.CANCELLED);
        intentStatus = "processing";
        assertThatThrownBy(() -> provider.cancel("pi_1")).hasMessageContaining("still processing");
    }

    @Test
    void refusesALiveKey() {
        assertThatThrownBy(() -> new StripeProvider("sk_" + "live_x", "http://localhost"))
                .hasMessageContaining("test-mode");
    }
}
