package com.example.shop.inventory;

import com.example.shop.messaging.MessageReader;
import com.example.shop.messaging.ReserveStock;
import com.example.shop.messaging.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class InventoryCommandListener {

    private final MessageReader messages;
    private final StockReservations reservations;

    InventoryCommandListener(MessageReader messages, StockReservations reservations) {
        this.messages = messages;
        this.reservations = reservations;
    }

    @KafkaListener(topics = Topics.INVENTORY_COMMANDS)
    void on(ConsumerRecord<String, String> record) {
        // Someone is waiting for an answer to a command, so an unknown one must not vanish silently.
        if (!messages.type(record).equals("ReserveStock")) {
            throw new IllegalArgumentException("Unknown command " + messages.type(record));
        }
        reservations.reserve(messages.id(record), messages.read(record, ReserveStock.class));
    }
}
