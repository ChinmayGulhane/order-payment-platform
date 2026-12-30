package com.example.shop.payment;

import com.stripe.net.Webhook;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Moves no money. Behaves like Stripe where it matters here: repeatable creates, one winner between paying and
 * cancelling, and results sent as signed webhooks over HTTP. Keeps its state in memory, so run only one instance.
 */
@Component
@ConditionalOnProperty(name = "shop.payment.provider", havingValue = "fake")
class FakeProvider implements PaymentProvider {

    private record Intent(UUID paymentId, long amountMinor, String currency, String status) {
    }

    private final Map<String, Intent> intents = new HashMap<>();
    private final String webhookSecret;
    private final Environment environment;

    FakeProvider(@Value("${shop.payment.webhook-secret}") String webhookSecret, Environment environment) {
        this.webhookSecret = webhookSecret;
        this.environment = environment;
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public synchronized Created create(UUID paymentId, UUID orderId, long amountMinor, String currency) {
        String ref = "pi_fake_" + paymentId;
        intents.putIfAbsent(ref, new Intent(paymentId, amountMinor, currency, "open"));
        return new Created(ref, ref + "_secret");
    }

    @Override
    public synchronized Outcome cancel(String providerRef) {
        var intent = intents.get(providerRef);
        if (intent != null && intent.status().equals("succeeded")) return Outcome.SUCCEEDED;
        if (intent != null) close(providerRef, "canceled");
        return Outcome.CANCELLED;
    }

    /** Plays the customer entering a good or a bad card. Returns false if the payment is already over. */
    boolean pay(String providerRef, boolean approve) {
        Intent intent;
        synchronized (this) {
            intent = intents.get(providerRef);
            if (intent == null || !intent.status().equals("open")) return false;
            if (approve) close(providerRef, "succeeded");
        }
        deliver(event("evt_fake_" + UUID.randomUUID(), providerRef, intent, approve));
        return true;
    }

    private void close(String ref, String status) {
        intents.computeIfPresent(ref, (key, old) ->
                new Intent(old.paymentId(), old.amountMinor(), old.currency(), status));
    }

    private static String event(String id, String ref, Intent intent, boolean approved) {
        return """
                {"id":"%s","type":"%s","data":{"object":{"id":"%s","amount":%d,"currency":"%s",\
                "metadata":{"payment_id":"%s"}%s}}}""".formatted(id,
                approved ? "payment_intent.succeeded" : "payment_intent.payment_failed", ref, intent.amountMinor(),
                intent.currency().toLowerCase(), intent.paymentId(),
                approved ? "" : ",\"last_payment_error\":{\"code\":\"card_declined\"}");
    }

    private void deliver(String body) {
        String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        RestClient.create().post().uri("http://127.0.0.1:" + port + "/webhooks/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Stripe-Signature", sign(body, webhookSecret, System.currentTimeMillis() / 1000))
                .body(body)
                .retrieve().toBodilessEntity();
    }

    static String sign(String body, String secret, long epochSeconds) {
        try {
            return "t=" + epochSeconds + ",v1=" + Webhook.Util.computeHmacSha256(secret, epochSeconds + "." + body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
