package com.example.shop.payment;

import com.example.shop.payment.Payments.Payment;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class PaymentController {

    private final Payments payments;
    private final PaymentProvider provider;
    private final Optional<FakeProvider> fake;

    PaymentController(Payments payments, PaymentProvider provider, Optional<FakeProvider> fake) {
        this.payments = payments;
        this.provider = provider;
        this.fake = fake;
    }

    record View(UUID orderId, String status, BigDecimal amount, String currency, String provider, String clientSecret,
                String lastError) {
    }

    record TestCard(@NotNull Boolean approve) {
    }

    @GetMapping("/api/v1/payments/{orderId}")
    ResponseEntity<View> get(@PathVariable UUID orderId, @AuthenticationPrincipal Jwt token) {
        var payment = own(orderId, token);
        int digits = Currency.getInstance(payment.currency()).getDefaultFractionDigits();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new View(payment.orderId(),
                payment.status().name(), BigDecimal.valueOf(payment.amountMinor(), digits), payment.currency(),
                provider.name(), payment.clientSecret(), payment.lastError()));
    }

    /** Exists only with the fake provider. With Stripe, the card goes straight from the browser to Stripe. */
    @PostMapping("/api/v1/payments/{orderId}/test-card")
    ResponseEntity<Void> pay(@PathVariable UUID orderId, @RequestBody @jakarta.validation.Valid TestCard card,
                             @AuthenticationPrincipal Jwt token) {
        var provider = fake.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var payment = own(orderId, token);
        boolean accepted = payment.providerRef() != null && provider.pay(payment.providerRef(), card.approve());
        return ResponseEntity.status(accepted ? HttpStatus.NO_CONTENT : HttpStatus.CONFLICT).build();
    }

    private Payment own(UUID orderId, Jwt token) {
        return payments.byOrder(orderId)
                .filter(payment -> payment.customerId().toString().equals(token.getSubject()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
