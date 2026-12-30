package com.example.shop.inventory;

import com.example.shop.messaging.CommitReservation;
import com.example.shop.messaging.MessageReader;
import com.example.shop.messaging.ReleaseReservation;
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
        var id = messages.id(record);
        switch (messages.type(record)) {
            case "ReserveStock" -> reservations.reserve(id, messages.read(record, ReserveStock.class));
            case "CommitReservation" ->
                    reservations.commit(id, messages.read(record, CommitReservation.class).orderId());
            case "ReleaseReservation" ->
                    reservations.release(id, messages.read(record, ReleaseReservation.class).orderId());
            // Someone relies on a command being carried out, so an unknown one must not vanish silently.
            default -> throw new IllegalArgumentException("Unknown command " + messages.type(record));
        }
    }
}
