package com.example.shop.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.shop.testsupport.TestLoginServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Real tokens against the real security rules. The database is deliberately unreachable, so 503 means
 * "security let this through" and 401 or 403 mean it did not.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=false",
        "spring.datasource.url=jdbc:postgresql://localhost:1/orders",
        "spring.datasource.password=unused",
        "spring.kafka.listener.auto-startup=false",
        "shop.outbox.delay=PT1H",
        "shop.unpaid-check-delay=PT1H"
})
class AccessControlTest {

    private static final TestLoginServer LOGIN = new TestLoginServer(0);
    private static final String ORDERS = "/api/v1/orders";
    private static final String ADMIN = "/api/v1/admin/orders";

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void login(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", LOGIN::issuer);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", LOGIN::keysUrl);
    }

    @AfterAll
    static void stop() {
        LOGIN.stop();
    }

    static Stream<Arguments> matrix() {
        String customer = LOGIN.customerToken();
        return Stream.of(
                Arguments.of("customer, own area", ORDERS, customer, 503),
                Arguments.of("customer, admin area", ADMIN, customer, 403),
                Arguments.of("admin with MFA", ADMIN, LOGIN.adminToken("mfa"), 503),
                Arguments.of("admin without MFA", ADMIN, LOGIN.adminToken("basic"), 403),
                Arguments.of("admin, customer area", ORDERS, LOGIN.adminToken("mfa"), 403),
                Arguments.of("customer with MFA is still no admin", ADMIN,
                        LOGIN.token(claims -> claims.claim("acr", "mfa")), 403),
                Arguments.of("no roles", ORDERS,
                        LOGIN.token(claims -> claims.claim("realm_access", Map.of("roles", List.of()))), 403),
                Arguments.of("undeclared path", "/api/v1/anything", customer, 403),
                Arguments.of("no token", ORDERS, null, 401),
                Arguments.of("no token, admin area", ADMIN, null, 401),
                Arguments.of("forged signature", ORDERS, LOGIN.forgedToken(), 401),
                Arguments.of("expired", ORDERS, LOGIN.token(claims ->
                        claims.expirationTime(Date.from(Instant.now().minusSeconds(120)))), 401),
                Arguments.of("meant for another system", ORDERS,
                        LOGIN.token(claims -> claims.audience("another-api")), 401),
                Arguments.of("another issuer", ORDERS,
                        LOGIN.token(claims -> claims.issuer("https://evil.example")), 401));
    }

    @ParameterizedTest(name = "{0}: {3}")
    @MethodSource("matrix")
    void allowsOnlyTheRightTokens(String name, String path, String token, int expected) throws Exception {
        assertThat(get(path, token).statusCode()).isEqualTo(expected);
    }

    @Test
    void anOutageAsksTheClientToRetryAndHidesTheCause() throws Exception {
        assertThat(get(ORDERS, LOGIN.customerToken()).body())
                .contains("retry").doesNotContain("localhost", "jdbc", "Exception");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
