package com.example.shop.order.events;

import com.example.shop.messaging.Inbox;
import com.example.shop.messaging.MessageReader;
import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.RequestPayment;
import com.example.shop.messaging.StockRejected;
import com.example.shop.messaging.StockReserved;
import com.example.shop.messaging.Topics;
import com.example.shop.order.application.OrderRepository;
import com.example.shop.order.domain.OrderStatus;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class StockEventListener {

    private static final Logger log = LoggerFactory.getLogger(StockEventListener.class);
    private static final String ACTOR = "inventory-service";

    private final MessageReader messages;
    private final Inbox inbox;
    private final OrderRepository orders;
    private final Outbox outbox;

    StockEventListener(MessageReader messages, Inbox inbox, OrderRepository orders, Outbox outbox) {
        this.messages = messages;
        this.inbox = inbox;
        this.orders = orders;
        this.outbox = outbox;
    }

    @KafkaListener(topics = Topics.INVENTORY_EVENTS)
    @Transactional
    public void on(ConsumerRecord<String, String> record) {
        if (!inbox.isNew(messages.id(record))) return;

        switch (messages.type(record)) {
            case "StockReserved" -> {
                var event = messages.read(record, StockReserved.class);
                orders.recordReservation(event.orderId(), event.expiresAt()).ifPresent(order ->
                        outbox.add(Topics.PAYMENT_COMMANDS, order.id(), new RequestPayment(order.id(),
                                order.customerId(), order.totalMinor(), order.currency())));
            }
            case "StockRejected" -> {
                var event = messages.read(record, StockRejected.class);
                if (!orders.changeStatus(event.orderId(), OrderStatus.REJECTED, "Not enough stock", ACTOR)) {
                    log.warn("Ignored StockRejected for order {}: not allowed in its current status", event.orderId());
                }
            }
            // Inventory may announce new kinds of event before we care about them.
            default -> log.debug("Ignored event type {}", messages.type(record));
        }
    }
}
