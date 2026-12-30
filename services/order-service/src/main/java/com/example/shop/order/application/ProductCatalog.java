package com.example.shop.order.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface ProductCatalog {

    /** Products that are missing or not for sale are left out of the result. */
    Map<UUID, Product> find(Set<UUID> ids);

    record Product(UUID id, String sku, String name, long priceMinor, String currency) {
    }
}
