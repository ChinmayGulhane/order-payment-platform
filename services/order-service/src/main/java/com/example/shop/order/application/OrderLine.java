package com.example.shop.order.application;

import java.util.UUID;

/** What a customer may choose. Prices are deliberately absent. */
public record OrderLine(UUID productId, int quantity) {
}
