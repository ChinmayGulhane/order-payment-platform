package com.example.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.when;

import com.example.shop.testsupport.TestLoginServer;
import com.nimbusds.jwt.JWTParser;
import com.sun.net.httpserver.HttpServer;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** A real login round trip, with sessions in memory. RedisIT covers Redis. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration",
        "server.servlet.session.cookie.name=session", // The real name and Secure flag need HTTPS.
        "server.servlet.session.cookie.secure=false",
        "shop.login.client-secret=test"
})
class GatewayTest {

    record Received(String path, String authorization, String cookie) {
    }

    private static final TestLoginServer LOGIN = new TestLoginServer(0);
    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVICE = service();

    @LocalServerPort
    int port;

    @MockitoBean
    RateLimiter limiter;

    private final CookieManager cookies = new CookieManager();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        String service = "http://127.0.0.1:" + SERVICE.getAddress().getPort();
        registry.add("shop.order-url", () -> service);
        registry.add("shop.inventory-url", () -> service);
        registry.add("shop.login.public-url", LOGIN::issuer);
        registry.add("shop.login.internal-url", LOGIN::issuer);
    }

    @BeforeEach
    void forget() {
        RECEIVED.clear();
    }

    @AfterAll
    static void stop() {
        LOGIN.stop();
        SERVICE.stop(0);
    }

    @Test
    void visitorsSeeProductsButNotOrders() throws Exception {
        assertThat(get("/api/v1/products").statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/orders").statusCode()).isEqualTo(401);
        assertThat(get("/api/me").body()).contains("\"loggedIn\":false");
        assertThat(RECEIVED).extracting(Received::path).containsExactly("/api/v1/products");
    }

    @Test
    void pathsThatAreNotListedNeverReachAService() throws Exception {
        login("");
        for (String path : List.of("/internal/products?ids=1", "/api/v1/unknown", "/api/v1/products/../../internal/products",
                "/actuator/env")) {
            assertThat(get(path).statusCode()).as(path).isBetween(400, 499);
        }
        assertThat(RECEIVED).isEmpty();
    }

    @Test
    void loginGivesTheServiceATokenAndTheBrowserOnlyACookie() throws Exception {
        login("");

        assertThat(get("/api/me").body()).contains("\"name\":\"customer\"", "\"admin\":false");
        assertThat(get("/api/v1/orders").statusCode()).isEqualTo(200);

        var received = RECEIVED.getLast();
        assertThat(received.cookie()).isNull();
        assertThat(subject(received)).isEqualTo(TestLoginServer.CUSTOMER.toString());
        assertThat(cookies.getCookieStore().getCookies()).isNotEmpty()
                .noneMatch(cookie -> cookie.getValue().contains("eyJ")); // How every JWT starts.
        assertThat(cookie("session").isHttpOnly()).isTrue();
    }

    @Test
    void adminLoginAsksForMfa() throws Exception {
        login("?level=mfa");

        assertThat(get("/api/me").body()).contains("\"admin\":true", "\"usedMfa\":true");
        get("/api/v1/admin/orders");
        assertThat(JWTParser.parse(token(RECEIVED.getLast())).getJWTClaimsSet().getStringClaim("acr")).isEqualTo("mfa");
    }

    @Test
    void loginChangesTheSessionId() throws Exception {
        browserWithoutRedirects().send(request("/oauth2/authorization/shop").build(), text());
        String before = cookie("session").getValue();
        login("");
        assertThat(cookie("session").getValue()).isNotEqualTo(before);
    }

    @Test
    void aTokenSentByTheCallerIsNotTrustedOrForwarded() throws Exception {
        var forged = request("/api/v1/orders").header("Authorization", "Bearer " + LOGIN.adminToken("mfa")).build();
        assertThat(browser.send(forged, text()).statusCode()).isEqualTo(401);

        login("");
        browser.send(forged, text());
        assertThat(subject(RECEIVED.getLast())).isEqualTo(TestLoginServer.CUSTOMER.toString());
    }

    @Test
    void changesNeedACsrfToken() throws Exception {
        login("");
        get("/api/me");

        assertThat(post("/api/v1/orders", null).statusCode()).isEqualTo(403);
        assertThat(RECEIVED).isEmpty();
        assertThat(post("/api/v1/orders", cookie("XSRF-TOKEN").getValue()).statusCode()).isEqualTo(200);
    }

    @Test
    void aLoginAnswerWeDidNotAskForIsRefused() throws Exception {
        browserWithoutRedirects().send(request("/login/oauth2/code/shop?code=stolen&state=guess").build(), text());
        assertThat(get("/api/me").body()).contains("\"loggedIn\":false");
    }

    @Test
    void logoutEndsBothSessions() throws Exception {
        login("");
        get("/api/me");

        var answer = post("/logout", cookie("XSRF-TOKEN").getValue());

        assertThat(answer.body()).contains(LOGIN.issuer() + "/protocol/openid-connect/logout", "id_token_hint=eyJ");
        assertThat(get("/api/v1/orders").statusCode()).isEqualTo(401);
    }

    @Test
    void tooManyRequestsAreRefused() throws Exception {
        when(limiter.count(startsWith("ip:"))).thenReturn(121L);
        var answer = get("/api/v1/products");
        assertThat(answer.statusCode()).isEqualTo(429);
        assertThat(answer.headers().firstValue("Retry-After")).contains("60");
        assertThat(RECEIVED).isEmpty();
    }

    private void login(String query) throws Exception {
        browser.send(request("/oauth2/authorization/shop" + query).build(), text());
        assertThat(get("/api/me").body()).contains("\"loggedIn\":true");
    }

    private HttpClient browserWithoutRedirects() {
        return HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return browser.send(request(path).build(), text());
    }

    private HttpResponse<String> post(String path, String csrf) throws Exception {
        var request = request(path).POST(HttpRequest.BodyPublishers.ofString("{}"))
                .header("Content-Type", "application/json");
        if (csrf != null) request.header("X-XSRF-TOKEN", csrf);
        return browser.send(request.build(), text());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    private HttpCookie cookie(String name) {
        return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name)).findFirst()
                .orElseThrow();
    }

    private static HttpResponse.BodyHandler<String> text() {
        return HttpResponse.BodyHandlers.ofString();
    }

    private static String token(Received received) {
        return received.authorization().substring("Bearer ".length());
    }

    private static String subject(Received received) throws Exception {
        return JWTParser.parse(token(received)).getJWTClaimsSet().getSubject();
    }

    private static HttpServer service() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                var headers = exchange.getRequestHeaders();
                RECEIVED.add(new Received(exchange.getRequestURI().getPath(), headers.getFirst("Authorization"),
                        headers.getFirst("Cookie")));
                byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
