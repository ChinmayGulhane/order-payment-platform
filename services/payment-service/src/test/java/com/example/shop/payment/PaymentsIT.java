package com.example.shop.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.messaging.CancelPayment;
import com.example.shop.payment.Payments.Payment;
import com.example.shop.payment.Payments.Status;
import com.example.shop.testsupport.TestLoginServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

class PaymentsIT extends PaymentTestBase {

    private static final String SUCCEEDED = "payment_intent.succeeded";

    @Autowired
    FakeProvider provider;

    @LocalServerPort
    int port;

    @Test
    void twentyCopiesOfOneWebhookCountOnce() throws Exception {
        var payment = openPayment();
        String body = event(payment, SUCCEEDED, payment.amountMinor());

        var answers = runAll(Collections.nCopies(20, () -> webhook(body, sign(body))));

        assertThat(answers).containsOnly(200);
        assertThat(status(payment)).isEqualTo(Status.SUCCEEDED);
        assertThat(events(payment.orderId())).containsExactly("PaymentReady", "PaymentSucceeded");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE target_id = ?", Integer.class,
                payment.id().toString())).isEqualTo(1);
    }

    @Test
    void differentEventsReportingTheSameSuccessCountOnce() throws Exception {
        var payment = openPayment();
        send(payment, SUCCEEDED);
        send(payment, SUCCEEDED);
        assertThat(events(payment.orderId())).containsExactly("PaymentReady", "PaymentSucceeded");
    }

    @Test
    void refusesForgedAlteredReplayedAndUnsignedWebhooks() throws Exception {
        var payment = openPayment();
        String body = event(payment, SUCCEEDED, payment.amountMinor());
        long now = System.currentTimeMillis() / 1000;

        assertThat(webhook(body, FakeProvider.sign(body, "another-secret", now))).as("forged").isEqualTo(400);
        assertThat(webhook(body.replace("58882", "1"), sign(body))).as("altered").isEqualTo(400);
        assertThat(webhook(body, FakeProvider.sign(body, SECRET, now - 600))).as("replayed").isEqualTo(400);
        assertThat(webhook(body, "")).as("unsigned").isEqualTo(400);

        assertThat(status(payment)).isEqualTo(Status.AWAITING_CUSTOMER);
        // The genuine one still works, so the refused copies did not use up its ID.
        assertThat(webhook(body, sign(body))).isEqualTo(200);
        assertThat(status(payment)).isEqualTo(Status.SUCCEEDED);
    }

    @Test
    void lateWebhooksCannotMoveAPaymentBackwards() throws Exception {
        var payment = openPayment();
        send(payment, SUCCEEDED);
        send(payment, "payment_intent.payment_failed");
        send(payment, "payment_intent.canceled");

        var after = payments.byId(payment.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(Status.SUCCEEDED);
        assertThat(after.lastError()).isNull();
        assertThat(events(payment.orderId())).containsExactly("PaymentReady", "PaymentSucceeded");
    }

    @Test
    void aWebhookForAnotherAmountConfirmsNothing() throws Exception {
        var payment = openPayment();
        String body = event(payment, SUCCEEDED, 1);
        webhook(body, sign(body));
        assertThat(status(payment)).isEqualTo(Status.AWAITING_CUSTOMER);
    }

    @Test
    void aRepeatedRequestCreatesOnePayment() {
        var order = UUID.randomUUID();
        payments.request(command(order));
        payments.request(command(order));
        assertThat(events(order)).containsExactly("PaymentReady");
    }

    @Test
    void aRequestInterruptedAfterCallingTheProviderCanBeRepeated() {
        var payment = openPayment();
        // As if we crashed before saving the provider's answer.
        jdbc.update("UPDATE payments SET status = 'CREATED', provider_ref = NULL, client_secret = NULL WHERE id = ?",
                payment.id());
        payments.request(command(payment.orderId()));
        assertThat(payments.byId(payment.id()).orElseThrow().providerRef()).isEqualTo(payment.providerRef());
    }

    @Test
    void aRequestArrivingAfterItsCancellationCreatesNothing() {
        var order = UUID.randomUUID();
        payments.cancel(cancel(order));
        payments.request(command(order));
        assertThat(payments.byOrder(order).orElseThrow().providerRef()).isNull();
        assertThat(events(order)).containsExactly("PaymentCancelled");
    }

    @Test
    void cancellingFindsASuccessWhoseWebhookWasLost() {
        var payment = openPayment();
        provider.pay(payment.providerRef(), true);
        jdbc.update("UPDATE payments SET status = 'AWAITING_CUSTOMER' WHERE id = ?", payment.id());

        payments.cancel(cancel(payment.orderId()));

        assertThat(status(payment)).isEqualTo(Status.SUCCEEDED);
        assertThat(events(payment.orderId())).doesNotContain("PaymentCancelled");
    }

    @Test
    void payingAndCancellingTogetherAlwaysHasOneWinner() throws Exception {
        var open = new ArrayList<Payment>();
        var work = new ArrayList<Callable<Boolean>>();
        for (int i = 0; i < 40; i++) {
            var payment = openPayment();
            open.add(payment);
            work.add(() -> provider.pay(payment.providerRef(), true));
            work.add(() -> {
                payments.cancel(cancel(payment.orderId()));
                return null;
            });
        }
        var results = runAll(work);

        for (int i = 0; i < open.size(); i++) {
            boolean moneyTaken = results.get(i * 2);
            var expected = moneyTaken ? Status.SUCCEEDED : Status.CANCELLED;
            assertThat(status(open.get(i))).isEqualTo(expected);
            assertThat(events(open.get(i).orderId())).as("never both endings")
                    .contains(moneyTaken ? "PaymentSucceeded" : "PaymentCancelled")
                    .doesNotContain(moneyTaken ? "PaymentCancelled" : "PaymentSucceeded");
        }
    }

    @Test
    void aCustomerCanRetryADeclinedCard() throws Exception {
        var payment = openPayment();
        String path = "/api/v1/payments/" + payment.orderId();
        String token = LOGIN.customerToken();

        assertThat(call("POST", path + "/test-card", token, "{\"approve\":false}").statusCode()).isEqualTo(204);
        assertThat(call("GET", path, token, "").body())
                .contains("\"amount\":588.82", "AWAITING_CUSTOMER", "card_declined");
        assertThat(call("POST", path + "/test-card", token, "{\"approve\":true}").statusCode()).isEqualTo(204);
        assertThat(call("GET", path, token, "").body()).contains("SUCCEEDED", "\"clientSecret\":null");
        assertThat(call("POST", path + "/test-card", token, "{\"approve\":true}").statusCode()).isEqualTo(409);
    }

    @Test
    void nobodyElseCanSeeOrPayIt() throws Exception {
        var payment = openPayment();
        String path = "/api/v1/payments/" + payment.orderId();
        String stranger = LOGIN.token(claims -> claims.subject(UUID.randomUUID().toString()));

        assertThat(call("GET", path, stranger, "").statusCode()).isEqualTo(404);
        assertThat(call("POST", path + "/test-card", stranger, "{\"approve\":true}").statusCode()).isEqualTo(404);
        assertThat(call("GET", path, LOGIN.adminToken("mfa"), "").statusCode()).isEqualTo(403);
        assertThat(call("GET", path, null, "").statusCode()).isEqualTo(401);
        assertThat(status(payment)).isEqualTo(Status.AWAITING_CUSTOMER);
    }

    @Test
    void theApplicationCannotRewriteItsAuditLog() {
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log")).hasMessageContaining("permission denied");
    }

    private Status status(Payment payment) {
        return payments.byId(payment.id()).orElseThrow().status();
    }

    private static CancelPayment cancel(UUID order) {
        return new CancelPayment(order, TestLoginServer.CUSTOMER, 58_882, "INR");
    }

    private void send(Payment payment, String type) throws Exception {
        String body = event(payment, type, payment.amountMinor());
        assertThat(webhook(body, sign(body))).isEqualTo(200);
    }

    private static String event(Payment payment, String type, long amount) {
        return """
                {"id":"evt_%s","type":"%s","data":{"object":{"id":"%s","amount":%d,"currency":"inr",\
                "metadata":{"payment_id":"%s"}}}}"""
                .formatted(UUID.randomUUID(), type, payment.providerRef(), amount, payment.id());
    }

    private static String sign(String body) {
        return FakeProvider.sign(body, SECRET, System.currentTimeMillis() / 1000);
    }

    private int webhook(String body, String signature) throws Exception {
        return send(HttpRequest.newBuilder(uri("/webhooks/payments")).header("Stripe-Signature", signature)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))).statusCode();
    }

    private HttpResponse<String> call(String method, String path, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return send(request);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static <T> List<T> runAll(List<Callable<T>> work) throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            var results = new ArrayList<T>();
            for (var result : executor.invokeAll(work)) results.add(result.get());
            return results;
        }
    }
}
