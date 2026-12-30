package com.example.shop.order.events;

import com.example.shop.messaging.CancelPayment;
import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.Topics;
import com.example.shop.order.application.OrderRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Asks for the payment to be cancelled once the reservation time is up. The order itself changes only when Payment
 * answers, because the customer may be paying at this very moment.
 */
@Component
public class UnpaidOrders {

    private static final int BATCH = 100;

    private final OrderRepository orders;
    private final Outbox outbox;

    UnpaidOrders(OrderRepository orders, Outbox outbox) {
        this.orders = orders;
        this.outbox = outbox;
    }

    @Scheduled(initialDelayString = "${shop.unpaid-check-delay:PT15S}", fixedDelayString = "${shop.unpaid-check-delay:PT15S}")
    @Transactional
    public void cancelExpired() {
        for (var order : orders.claimExpired(BATCH)) {
            outbox.add(Topics.PAYMENT_COMMANDS, order.id(),
                    new CancelPayment(order.id(), order.customerId(), order.totalMinor(), order.currency()));
        }
    }
}
