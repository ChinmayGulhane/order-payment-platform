package com.example.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Needs Docker: Redis has no official Windows build. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shop.login.client-secret=test")
class RedisIT {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(6379);

    @LocalServerPort
    int port;

    @Autowired
    RateLimiter limiter;

    @Autowired
    StringRedisTemplate redis;

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Test
    void countsPerCallerAndForgetsAfterAMinute() {
        String caller = UUID.randomUUID().toString();
        assertThat(limiter.count(caller)).isEqualTo(1);
        assertThat(limiter.count(caller)).isEqualTo(2);
        assertThat(limiter.count(UUID.randomUUID().toString())).isEqualTo(1);
        assertThat(redis.getExpire("rate:" + caller)).isBetween(1L, 60L);
    }

    @Test
    void sessionsAreStoredInRedisWithASafeCookie() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var answer = client.send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/oauth2/authorization/shop")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(answer.headers().allValues("Set-Cookie"))
                    .anySatisfy(cookie -> assertThat(cookie).startsWith("__Host-session=")
                            .contains("Path=/", "Secure", "HttpOnly", "SameSite=Lax").doesNotContain("Domain"));
        }
        assertThat(redis.keys("spring:session:*")).isNotEmpty();
    }
}
