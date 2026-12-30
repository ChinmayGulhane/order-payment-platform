package com.example.shop.payment;

import com.example.shop.messaging.CancelPayment;
import com.example.shop.messaging.MessageReader;
import com.example.shop.messaging.RequestPayment;
import com.example.shop.messaging.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class PaymentCommandListener {

    private final MessageReader messages;
    private final Payments payments;

    PaymentCommandListener(MessageReader messages, Payments payments) {
        this.messages = messages;
        this.payments = payments;
    }

    @KafkaListener(topics = Topics.PAYMENT_COMMANDS)
    void on(ConsumerRecord<String, String> record) {
        switch (messages.type(record)) {
            case "RequestPayment" -> payments.request(messages.read(record, RequestPayment.class));
            case "CancelPayment" -> payments.cancel(messages.read(record, CancelPayment.class));
            default -> throw new IllegalArgumentException("Unknown command " + messages.type(record));
        }
    }
}
