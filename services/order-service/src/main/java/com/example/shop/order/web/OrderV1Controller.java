package com.example.shop.order.web;

import com.example.shop.order.application.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
class OrderV1Controller {

    private final OrderService orders;

    OrderV1Controller(OrderService orders) {
        this.orders = orders;
    }

    /** 202, because stock and payment are still to come. */
    @PostMapping
    ResponseEntity<OrderV1.Response> create(
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9_-]{8,100}") String key,
            @RequestBody @Valid OrderV1.CreateRequest body, @AuthenticationPrincipal Jwt token) {
        var placed = orders.place(customerId(token), key, body.toLines());
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/orders/" + placed.order().id()))
                .header("Idempotent-Replayed", String.valueOf(placed.replayed()))
                .body(OrderV1.Response.from(placed.order()));
    }

    @GetMapping("/{id}")
    OrderV1.Response get(@PathVariable UUID id, @AuthenticationPrincipal Jwt token) {
        return OrderV1.Response.from(orders.get(id, customerId(token)));
    }

    @GetMapping
    OrderV1.PageResponse list(@RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                              @AuthenticationPrincipal Jwt token) {
        return OrderV1.PageResponse.from(orders.list(customerId(token), page, size), page, size);
    }

    /** Always from the verified token, never from anything the caller can type. */
    private static UUID customerId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
