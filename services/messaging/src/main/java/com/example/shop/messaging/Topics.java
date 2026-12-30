package com.example.shop.messaging;

import java.util.List;

/** Messages are keyed by order ID, so everything about one order stays in one partition and in order. */
public final class Topics {

    public static final String INVENTORY_COMMANDS = "inventory.commands";
    public static final String INVENTORY_EVENTS = "inventory.events";
    public static final String PAYMENT_COMMANDS = "payment.commands";
    public static final String PAYMENT_EVENTS = "payment.events";

    static final List<String> ALL = List.of(INVENTORY_COMMANDS, INVENTORY_EVENTS, PAYMENT_COMMANDS, PAYMENT_EVENTS);

    private Topics() {
    }
}
