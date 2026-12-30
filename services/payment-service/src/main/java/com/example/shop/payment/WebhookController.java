package com.example.shop.payment;

import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Open to the internet, so the signature is the only proof that a message comes from the provider. */
@RestController
class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);
    /** An older signature may be a recording that someone is playing back. */
    private static final long MAX_AGE_SECONDS = 300;

    private final Payments payments;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final String secret;

    WebhookController(Payments payments, JdbcClient jdbc, JsonMapper json,
                      @Value("${shop.payment.webhook-secret}") String secret) {
        if (secret.isBlank()) throw new IllegalArgumentException("A webhook secret is required");
        this.payments = payments;
        this.jdbc = jdbc;
        this.json = json;
        this.secret = secret;
    }

    /**
     * The body stays a string until it is verified, because parsing and rewriting JSON would change the signed bytes.
     * Recording the event and acting on it commit together: if we fail, the provider gets a 500 and sends it again.
     */
    @PostMapping("/webhooks/payments")
    @Transactional
    public ResponseEntity<Void> receive(@RequestBody String body,
                                        @RequestHeader(name = "Stripe-Signature", defaultValue = "") String signature) {
        try {
            Webhook.Signature.verifyHeader(body, signature, secret, MAX_AGE_SECONDS);
        } catch (SignatureVerificationException e) {
            log.warn("Refused a webhook: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        var event = json.readTree(body);
        String type = event.path("type").asString();
        boolean isNew = jdbc.sql("""
                        INSERT INTO webhook_events (provider_event_id, type, payload) VALUES (?, ?, ?)
                        ON CONFLICT DO NOTHING""")
                .params(event.path("id").asString(), type, body).update() == 1;
        if (isNew) apply(type, event.path("data").path("object"));
        return ResponseEntity.ok().build();
    }

    private void apply(String type, JsonNode intent) {
        // Our own ID, which we attached when creating the payment.
        String paymentId = intent.path("metadata").path("payment_id").asString("");
        if (paymentId.isEmpty()) return; // Something else happening in the same provider account.

        var payment = payments.byId(UUID.fromString(paymentId));
        if (payment.isEmpty() || payment.get().amountMinor() != intent.path("amount").asLong()
                || !payment.get().currency().equalsIgnoreCase(intent.path("currency").asString())) {
            log.error("Webhook {} does not match payment {}", type, paymentId);
            return;
        }
        switch (type) {
            case "payment_intent.succeeded" -> payments.succeeded(payment.get().id());
            case "payment_intent.canceled" -> payments.cancelled(payment.get().id());
            case "payment_intent.payment_failed" -> payments.declined(payment.get().id(),
                    intent.path("last_payment_error").path("code").asString("declined"));
            default -> log.debug("Ignored webhook type {}", type);
        }
    }
}
