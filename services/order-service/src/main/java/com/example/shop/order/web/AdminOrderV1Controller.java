package com.example.shop.order.web;

import com.example.shop.order.application.OrderService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@link SecurityConfiguration} allows only administrators who logged in with a second factor. */
@RestController
class AdminOrderV1Controller {

    private final OrderService orders;

    AdminOrderV1Controller(OrderService orders) {
        this.orders = orders;
    }

    record AdminOrder(UUID customerId, OrderV1.Summary order) {
    }

    record AdminPage(List<AdminOrder> orders, int page, int size, boolean hasNext) {
    }

    @GetMapping("/api/v1/admin/orders")
    AdminPage list(@RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var result = orders.listAll(page, size);
        return new AdminPage(result.orders().stream()
                .map(order -> new AdminOrder(order.customerId(), OrderV1.Summary.from(order))).toList(),
                page, size, result.hasNext());
    }
}
