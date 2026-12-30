package com.example.shop.order.catalog;

import com.example.shop.order.application.CatalogUnavailableException;
import com.example.shop.order.application.ProductCatalog;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** After repeated failures the breaker opens and calls fail at once, instead of each waiting for a timeout. */
@Component
class InventoryCatalog implements ProductCatalog {

    private final RestClient http;
    private final CircuitBreaker breaker = CircuitBreaker.of("inventory", CircuitBreakerConfig.custom()
            .slidingWindowSize(10)
            .minimumNumberOfCalls(5)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .build());

    InventoryCatalog(@Value("${shop.inventory-url}") String url) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        this.http = RestClient.builder().baseUrl(url).requestFactory(requests).build();
    }

    @Override
    public Map<UUID, Product> find(Set<UUID> ids) {
        try {
            return breaker.executeSupplier(() -> fetch(ids)).stream()
                    .collect(Collectors.toMap(Product::id, Function.identity()));
        } catch (RestClientException | CallNotPermittedException e) {
            throw new CatalogUnavailableException(e);
        }
    }

    private List<Product> fetch(Set<UUID> ids) {
        String joined = ids.stream().map(UUID::toString).collect(Collectors.joining(","));
        return http.get()
                .uri("/internal/products?ids={ids}", joined)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }
}
