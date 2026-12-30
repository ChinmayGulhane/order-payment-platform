package com.example.shop.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.shop.order.application.OrderException.Reason;
import com.example.shop.order.application.OrderRepository.StoredKey;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrderServiceTest {

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID MUG = UUID.randomUUID();
    private static final UUID BAG = UUID.randomUUID();
    private static final String KEY = "key-12345";
    private static final List<OrderLine> ONE_MUG = List.of(new OrderLine(MUG, 1));

    private final OrderRepository repository = mock();
    private final ProductCatalog catalog = mock();
    private final OrderService service = new OrderService(repository, catalog,
            Clock.fixed(Instant.parse("2026-12-30T10:00:00.123456789Z"), ZoneOffset.UTC), 1800);

    @BeforeEach
    void setUp() {
        when(repository.nextId()).thenReturn(UUID.randomUUID());
        when(catalog.find(any())).thenReturn(Map.of(MUG, product(MUG, "INR")));
    }

    @Test
    void storesANewOrderAtTheCatalogPrice() {
        var placed = service.place(CUSTOMER, KEY, ONE_MUG);

        assertThat(placed.replayed()).isFalse();
        assertThat(placed.order().totalMinor()).isEqualTo(1180);
        assertThat(placed.order().createdAt()).isEqualTo("2026-12-30T10:00:00.123456Z");
        verify(repository).createOnce(placed.order(), KEY, OrderService.hash(ONE_MUG));
    }

    @Test
    void replayReturnsTheFirstOrderWithoutAskingTheCatalog() {
        var first = existingOrder();
        when(repository.findKey(CUSTOMER, KEY))
                .thenReturn(Optional.of(new StoredKey(OrderService.hash(ONE_MUG), first.id())));

        var placed = service.place(CUSTOMER, KEY, ONE_MUG);

        assertThat(placed.replayed()).isTrue();
        assertThat(placed.order()).isEqualTo(first);
        verifyNoInteractions(catalog);
        verify(repository, never()).createOnce(any(), any(), any());
    }

    @Test
    void loserOfARaceReturnsTheWinnersOrder() {
        var winner = existingOrder();
        when(repository.createOnce(any(), eq(KEY), any()))
                .thenReturn(Optional.of(new StoredKey(OrderService.hash(ONE_MUG), winner.id())));

        var placed = service.place(CUSTOMER, KEY, ONE_MUG);

        assertThat(placed.replayed()).isTrue();
        assertThat(placed.order()).isEqualTo(winner);
    }

    @Test
    void refusesAKeyReusedForDifferentItems() {
        when(repository.findKey(CUSTOMER, KEY)).thenReturn(Optional.of(new StoredKey("other", UUID.randomUUID())));

        assertRefused(ONE_MUG, Reason.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void refusesUnknownProductsAndMixedCurrencies() {
        assertRefused(List.of(new OrderLine(BAG, 1)), Reason.UNKNOWN_PRODUCT);

        when(catalog.find(any())).thenReturn(Map.of(MUG, product(MUG, "INR"), BAG, product(BAG, "USD")));
        assertRefused(List.of(new OrderLine(MUG, 1), new OrderLine(BAG, 1)), Reason.MIXED_CURRENCIES);

        verify(repository, never()).createOnce(any(), any(), any());
    }

    @Test
    void hashIgnoresItemOrderButNotQuantity() {
        var mug = new OrderLine(MUG, 1);
        var bag = new OrderLine(BAG, 2);

        assertThat(OrderService.hash(List.of(mug, bag))).isEqualTo(OrderService.hash(List.of(bag, mug)));
        assertThat(OrderService.hash(List.of(mug))).isNotEqualTo(OrderService.hash(List.of(new OrderLine(MUG, 2))));
    }

    @Test
    void reportsWhetherAnotherPageExists() {
        var order = existingOrder();
        when(repository.list(any(), anyInt(), anyLong())).thenReturn(List.of(order, order, order));

        var page = service.list(CUSTOMER, 3, 2);

        assertThat(page.orders()).hasSize(2);
        assertThat(page.hasNext()).isTrue();
        verify(repository).list(CUSTOMER, 3, 6);
    }

    private void assertRefused(List<OrderLine> lines, Reason reason) {
        assertThatThrownBy(() -> service.place(CUSTOMER, KEY, lines))
                .isInstanceOfSatisfying(OrderException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private Order existingOrder() {
        var order = Order.place(UUID.randomUUID(), CUSTOMER, "INR",
                List.of(new OrderItem(MUG, "MUG", "Mug", 900, 1)), 1800, Instant.EPOCH);
        when(repository.find(order.id(), CUSTOMER)).thenReturn(Optional.of(order));
        return order;
    }

    private static ProductCatalog.Product product(UUID id, String currency) {
        return new ProductCatalog.Product(id, "SKU", "Name", 1000, currency);
    }
}
