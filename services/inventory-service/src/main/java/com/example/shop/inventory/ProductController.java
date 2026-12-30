package com.example.shop.inventory;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ProductController {

    private static final int MAX_IDS = 50;

    private final JdbcClient jdbc;

    ProductController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record PublicProduct(UUID id, String sku, String name, BigDecimal price, String currency, boolean inStock) {
    }

    record PricedProduct(UUID id, String sku, String name, long priceMinor, String currency) {
    }

    /** For customers. Shows whether an item is in stock, but not how many are left. */
    @GetMapping("/api/v1/products")
    List<PublicProduct> list() {
        return jdbc.sql("""
                        SELECT p.*, s.on_hand > s.reserved AS in_stock
                        FROM products p JOIN stock s ON s.product_id = p.id
                        WHERE p.active ORDER BY p.name, p.id LIMIT 100""")
                .query((rs, row) -> {
                    String currency = rs.getString("currency");
                    int digits = Currency.getInstance(currency).getDefaultFractionDigits();
                    return new PublicProduct(rs.getObject("id", UUID.class), rs.getString("sku"),
                            rs.getString("name"), BigDecimal.valueOf(rs.getLong("price_minor"), digits), currency,
                            rs.getBoolean("in_stock"));
                })
                .list();
    }

    /** For the order service. The gateway will not route /internal. */
    @GetMapping("/internal/products")
    List<PricedProduct> prices(@RequestParam Set<UUID> ids) {
        if (ids.isEmpty() || ids.size() > MAX_IDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ask for 1 to " + MAX_IDS + " products");
        }
        return jdbc.sql("SELECT id, sku, name, price_minor, currency FROM products WHERE active AND id IN (:ids)")
                .param("ids", ids)
                .query(PricedProduct.class)
                .list();
    }
}
