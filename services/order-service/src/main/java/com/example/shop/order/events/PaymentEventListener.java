package com.example.shop.order.events;

import com.example.shop.messaging.CommitReservation;
import com.example.shop.messaging.Inbox;
import com.example.shop.messaging.MessageReader;
import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.PaymentCancelled;
import com.example.shop.messaging.PaymentReady;
import com.example.shop.messaging.PaymentSucceeded;
import com.example.shop.messaging.ReleaseReservation;
import com.example.shop.messaging.Topics;
import com.example.shop.order.application.OrderRepository;
import com.example.shop.order.domain.OrderStatus;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final MessageReader messages;
    private final Inbox inbox;
    private final OrderRepository orders;
    private final Outbox outbox;

    PaymentEventListener(MessageReader messages, Inbox inbox, OrderRepository orders, Outbox outbox) {
        this.messages = messages;
        this.inbox = inbox;
        this.orders = orders;
        this.outbox = outbox;
    }

    @KafkaListener(topics = Topics.PAYMENT_EVENTS)
    @Transactional
    public void on(ConsumerRecord<String, String> record) {
        if (!inbox.isNew(messages.id(record))) return;

        switch (messages.type(record)) {
            case "PaymentReady" -> change(messages.read(record, PaymentReady.class).orderId(),
                    OrderStatus.AWAITING_PAYMENT, "Ready to be paid");
            case "PaymentSucceeded" -> {
                var id = messages.read(record, PaymentSucceeded.class).orderId();
                if (change(id, OrderStatus.CONFIRMED, "Payment received")) {
                    outbox.add(Topics.INVENTORY_COMMANDS, id, new CommitReservation(id));
                }
            }
            // Only now is it safe to sell the stock to someone else: this payment can no longer succeed.
            case "PaymentCancelled" -> {
                var id = messages.read(record, PaymentCancelled.class).orderId();
                if (change(id, OrderStatus.CANCELLED, "Not paid in time")) {
                    outbox.add(Topics.INVENTORY_COMMANDS, id, new ReleaseReservation(id));
                }
            }
            default -> log.debug("Ignored event type {}", messages.type(record));
        }
    }

    private boolean change(UUID orderId, OrderStatus target, String reason) {
        boolean changed = orders.changeStatus(orderId, target, reason, "payment-service");
        // Normal when Payment repeats an answer. Reconciliation (phase 5) looks for real disagreements.
        if (!changed) log.warn("Order {} did not become {}: not allowed in its current status", orderId, target);
        return changed;
    }
}
