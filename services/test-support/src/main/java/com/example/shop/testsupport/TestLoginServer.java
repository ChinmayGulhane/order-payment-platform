package com.example.shop.testsupport;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Stands in for Keycloak: the same paths and token layout, signed with a real key, but it approves every login at once.
 * A login that asks for "acr_values=mfa" becomes the administrator; any other becomes the customer.
 */
public final class TestLoginServer {

    public static final UUID CUSTOMER = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
    public static final UUID ADMIN = UUID.fromString("00000000-0000-7000-8000-0000000000bb");

    private final RSAKey key = newKey();
    private final Map<String, Map<String, String>> logins = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final String base;

    public TestLoginServer(int port) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/auth/realms/shop";
        String protocol = "/auth/realms/shop/protocol/openid-connect";
        server.createContext(protocol + "/certs", x -> json(x, 200, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext(protocol + "/auth", this::authorize);
        server.createContext(protocol + "/token", this::exchange);
        server.createContext(protocol + "/logout",
                x -> redirect(x, parameters(x.getRequestURI().getRawQuery()).get("post_logout_redirect_uri")));
        server.start();
    }

    public String issuer() {
        return base;
    }

    public String keysUrl() {
        return base + "/protocol/openid-connect/certs";
    }

    public void stop() {
        server.stop(0);
    }

    public String customerToken() {
        return token(claims -> {
        });
    }

    public String adminToken(String loginLevel) {
        return token(claims -> admin(claims, loginLevel));
    }

    /** A valid customer token, changed as the test needs. */
    public String token(Consumer<JWTClaimsSet.Builder> change) {
        return sign(key, change);
    }

    /** Looks right in every way except that another key signed it. */
    public String forgedToken() {
        return sign(newKey(), claims -> {
        });
    }

    private static void admin(JWTClaimsSet.Builder claims, String loginLevel) {
        claims.subject(ADMIN.toString()).claim("preferred_username", "admin").claim("acr", loginLevel)
                .claim("realm_access", Map.of("roles", List.of("admin")));
    }

    private String sign(RSAKey signingKey, Consumer<JWTClaimsSet.Builder> change) {
        var claims = new JWTClaimsSet.Builder().issuer(base).audience("shop-api").subject(CUSTOMER.toString())
                .claim("preferred_username", "customer").claim("acr", "basic")
                .claim("realm_access", Map.of("roles", List.of("customer")))
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300)));
        change.accept(claims);
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    claims.build());
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void authorize(HttpExchange exchange) throws IOException {
        var request = parameters(exchange.getRequestURI().getRawQuery());
        String code = UUID.randomUUID().toString();
        logins.put(code, request);
        redirect(exchange, request.get("redirect_uri") + "?code=" + code + "&state="
                + URLEncoder.encode(request.get("state"), StandardCharsets.UTF_8));
    }

    private void exchange(HttpExchange exchange) throws IOException {
        var form = parameters(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        var login = logins.remove(form.getOrDefault("code", ""));
        // A stolen code is useless without the verifier, which never leaves the gateway.
        if (login == null || !sha256(form.getOrDefault("code_verifier", "")).equals(login.get("code_challenge"))) {
            json(exchange, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        Consumer<JWTClaimsSet.Builder> user = "mfa".equals(login.get("acr_values"))
                ? claims -> admin(claims, "mfa")
                : claims -> {
                };
        String idToken = token(user.andThen(
                claims -> claims.audience(login.get("client_id")).claim("nonce", login.get("nonce"))));
        json(exchange, 200, """
                {"access_token":"%s","id_token":"%s","refresh_token":"unused","token_type":"Bearer",
                 "expires_in":300,"scope":"openid"}""".formatted(token(user), idToken));
    }

    private static Map<String, String> parameters(String query) {
        return Arrays.stream(query.split("&")).map(pair -> pair.split("=", 2)).filter(pair -> pair.length == 2)
                .collect(Collectors.toMap(pair -> pair[0],
                        pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
    }

    private static void redirect(HttpExchange exchange, String to) throws IOException {
        exchange.getResponseHeaders().add("Location", to);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String sha256(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
