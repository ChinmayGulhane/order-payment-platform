package com.example.shop.payment;

import com.example.shop.messaging.CancelPayment;
import com.example.shop.messaging.Outbox;
import com.example.shop.messaging.PaymentCancelled;
import com.example.shop.messaging.PaymentReady;
import com.example.shop.messaging.PaymentSucceeded;
import com.example.shop.messaging.RequestPayment;
import com.example.shop.messaging.Topics;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Calls to the provider happen outside database transactions, because a transaction cannot undo them and a slow
 * provider would hold connections. Instead every step may be repeated: the provider recognises our payment ID, and
 * each status change names the status it expects. That is why the commands need no inbox entry.
 */
@Service
class Payments {

    private static final Logger log = LoggerFactory.getLogger(Payments.class);

    enum Status { CREATED, AWAITING_CUSTOMER, SUCCEEDED, CANCELLED }

    record Payment(UUID id, UUID orderId, UUID customerId, long amountMinor, String currency, Status status,
                   String providerRef, String clientSecret, String lastError) {
    }

    private final JdbcClient jdbc;
    private final PaymentProvider provider;
    private final Outbox outbox;
    private final TransactionTemplate transaction;

    Payments(JdbcClient jdbc, PaymentProvider provider, Outbox outbox, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.provider = provider;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactions);
    }

    void request(RequestPayment command) {
        insert(command.orderId(), command.customerId(), command.amountMinor(), command.currency(), Status.CREATED);
        var payment = byOrder(command.orderId()).orElseThrow();
        if (payment.status() == Status.CREATED) createAtProvider(payment);
    }

    void cancel(CancelPayment command) {
        // With no payment yet, this row makes a late RequestPayment find the matter already closed.
        if (insert(command.orderId(), command.customerId(), command.amountMinor(), command.currency(),
                Status.CANCELLED)) {
            publish(new PaymentCancelled(command.orderId()), command.orderId());
            return;
        }
        var payment = byOrder(command.orderId()).orElseThrow();
        switch (payment.status()) {
            // The order service is asking again, so its earlier answer may have been lost.
            case CANCELLED -> publish(new PaymentCancelled(payment.orderId()), payment.orderId());
            case SUCCEEDED -> publish(new PaymentSucceeded(payment.orderId()), payment.orderId());
            case CREATED, AWAITING_CUSTOMER -> {
                // CREATED means an earlier attempt failed part-way. The provider may know the payment even if we don't.
                String ref = payment.providerRef() != null ? payment.providerRef() : createAtProvider(payment);
                switch (provider.cancel(ref)) {
                    case CANCELLED -> cancelled(payment.id());
                    case SUCCEEDED -> succeeded(payment.id());
                }
            }
        }
    }

    private String createAtProvider(Payment payment) {
        var created = provider.create(payment.id(), payment.orderId(), payment.amountMinor(), payment.currency());
        transaction.executeWithoutResult(status -> {
            int changed = jdbc.sql("""
                            UPDATE payments SET status = 'AWAITING_CUSTOMER', provider_ref = ?, client_secret = ?,
                                                updated_at = now()
                            WHERE id = ? AND status = 'CREATED'""")
                    .params(created.providerRef(), created.clientSecret(), payment.id()).update();
            if (changed == 1) add(new PaymentReady(payment.orderId()), payment.orderId());
        });
        return created.providerRef();
    }

    /** Called for webhooks and after a cancel that came too late. Only the first call has any effect. */
    void succeeded(UUID paymentId) {
        finish(paymentId, Status.SUCCEEDED);
    }

    void cancelled(UUID paymentId) {
        finish(paymentId, Status.CANCELLED);
    }

    private void finish(UUID paymentId, Status result) {
        transaction.executeWithoutResult(tx -> {
            var orderId = jdbc.sql("""
                            UPDATE payments SET status = ?, client_secret = NULL, updated_at = now()
                            WHERE id = ? AND status IN ('CREATED', 'AWAITING_CUSTOMER') RETURNING order_id""")
                    .params(result.name(), paymentId).query(UUID.class).optional();
            if (orderId.isEmpty()) {
                // A repeat is normal. A different ending would mean money and order disagree, so make it loud.
                byId(paymentId).filter(payment -> payment.status() != result).ifPresent(payment -> log.error(
                        "Payment {} is {} but the provider reports {}", paymentId, payment.status(), result));
                return;
            }
            jdbc.sql("""
                            INSERT INTO audit_log (actor, action, target_type, target_id, result)
                            VALUES (?, ?, 'payment', ?, 'SUCCESS')""")
                    .params("provider:" + provider.name(), "PAYMENT_" + result, paymentId.toString()).update();
            add(result == Status.SUCCEEDED ? new PaymentSucceeded(orderId.get()) : new PaymentCancelled(orderId.get()),
                    orderId.get());
        });
    }

    /** The payment stays open, so the customer can try another card. */
    void declined(UUID paymentId, String code) {
        jdbc.sql("""
                        UPDATE payments SET last_error = ?, updated_at = now()
                        WHERE id = ? AND status = 'AWAITING_CUSTOMER'""")
                .params(code, paymentId).update();
    }

    Optional<Payment> byId(UUID id) {
        return jdbc.sql("SELECT * FROM payments WHERE id = ?").param(id).query(Payment.class).optional();
    }

    Optional<Payment> byOrder(UUID orderId) {
        return jdbc.sql("SELECT * FROM payments WHERE order_id = ?").param(orderId).query(Payment.class).optional();
    }

    private boolean insert(UUID orderId, UUID customerId, long amountMinor, String currency, Status status) {
        return jdbc.sql("""
                        INSERT INTO payments (order_id, customer_id, amount_minor, currency, status)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT (order_id) DO NOTHING""")
                .params(orderId, customerId, amountMinor, currency, status.name()).update() == 1;
    }

    private void publish(Object event, UUID orderId) {
        transaction.executeWithoutResult(status -> add(event, orderId));
    }

    private void add(Object event, UUID orderId) {
        outbox.add(Topics.PAYMENT_EVENTS, orderId, event);
    }
}
