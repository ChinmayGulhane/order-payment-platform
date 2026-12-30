package com.example.shop.messaging;

/** Messages are keyed by order ID, so everything about one order stays in one partition and in order. */
public final class Topics {

    public static final String INVENTORY_COMMANDS = "inventory.commands";
    public static final String INVENTORY_EVENTS = "inventory.events";

    private Topics() {
    }
}
