package com.example.shop.payment;

import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "shop.payment.provider", havingValue = "stripe")
class StripeProvider implements PaymentProvider {

    private final StripeClient stripe;

    StripeProvider(@Value("${shop.payment.stripe-key}") String key,
                   @Value("${shop.payment.stripe-url:https://api.stripe.com}") String url) {
        if (!key.startsWith("sk_test_") && !key.startsWith("rk_test_")) {
            throw new IllegalArgumentException("Only Stripe test-mode keys are allowed in this project");
        }
        stripe = StripeClient.builder().setApiKey(key).setApiBase(url)
                .setConnectTimeout(2_000).setReadTimeout(10_000).setMaxNetworkRetries(1).build();
    }

    @Override
    public String name() {
        return "stripe";
    }

    @Override
    public Created create(UUID paymentId, UUID orderId, long amountMinor, String currency) {
        var intent = PaymentIntentCreateParams.builder()
                .setAmount(amountMinor)
                .setCurrency(currency.toLowerCase())
                .setAutomaticPaymentMethods(
                        PaymentIntentCreateParams.AutomaticPaymentMethods.builder().setEnabled(true).build())
                .putMetadata("payment_id", paymentId.toString())
                .putMetadata("order_id", orderId.toString())
                .build();
        try {
            // If our first request got through but its answer was lost, this key returns that same payment.
            var created = stripe.v1().paymentIntents().create(intent,
                    RequestOptions.builder().setIdempotencyKey(paymentId.toString()).build());
            return new Created(created.getId(), created.getClientSecret());
        } catch (StripeException e) {
            throw new IllegalStateException("Stripe could not create payment " + paymentId, e);
        }
    }

    @Override
    public Outcome cancel(String providerRef) {
        try {
            stripe.v1().paymentIntents().cancel(providerRef);
            return Outcome.CANCELLED;
        } catch (InvalidRequestException e) {
            return finalState(providerRef); // Usually "too late", so ask what did happen.
        } catch (StripeException e) {
            throw new IllegalStateException("Stripe could not cancel " + providerRef, e);
        }
    }

    private Outcome finalState(String providerRef) {
        try {
            String status = stripe.v1().paymentIntents().retrieve(providerRef).getStatus();
            return switch (status) {
                case "succeeded" -> Outcome.SUCCEEDED;
                case "canceled" -> Outcome.CANCELLED;
                // For example "processing": neither side has won yet, so the message is retried.
                default -> throw new IllegalStateException(providerRef + " is still " + status);
            };
        } catch (StripeException e) {
            throw new IllegalStateException("Stripe could not report on " + providerRef, e);
        }
    }
}
