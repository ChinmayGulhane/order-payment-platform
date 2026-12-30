package com.example.shop.order.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.shop.order.application.OrderException;
import com.example.shop.order.application.OrderException.Reason;
import com.example.shop.order.application.OrderLine;
import com.example.shop.order.application.OrderService;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(OrderV1Controller.class)
class OrderV1ControllerTest {

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private static final String LINE = "{\"productId\":\"" + PRODUCT + "\",\"quantity\":2}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    OrderService service;

    @Test
    void createsAnOrderAndIgnoresAPriceSentByTheClient() throws Exception {
        var order = Order.place(UUID.randomUUID(), CUSTOMER, "INR",
                List.of(new OrderItem(PRODUCT, "MUG-01", "Mug", 49_900, 2)), 1800, Instant.EPOCH);
        when(service.place(any(), any(), any())).thenReturn(new OrderService.Placed(order, false));

        mvc.perform(create("""
                        {"total": 1, "items": [{"productId": "%s", "quantity": 2, "unitPrice": 0.01}]}"""
                        .formatted(PRODUCT)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/orders/" + order.id()))
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(content().string(containsString("\"total\":1177.64")))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.customerId").doesNotExist());

        verify(service).place(CUSTOMER, "key-12345", List.of(new OrderLine(PRODUCT, 2)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"items\":[]}",
            "{\"items\":[null]}",
            "{\"items\":[{\"quantity\":1}]}",
            "{\"items\":[{\"productId\":\"00000000-0000-7000-8000-000000000001\",\"quantity\":0}]}",
            "{\"items\":[{\"productId\":\"00000000-0000-7000-8000-000000000001\",\"quantity\":101}]}",
            "{\"items\":[{\"productId\":\"not-a-uuid\",\"quantity\":1}]}",
            "{\"items\":[" + "{\"productId\":\"00000000-0000-7000-8000-000000000001\",\"quantity\":1},"
                    + "{\"productId\":\"00000000-0000-7000-8000-000000000001\",\"quantity\":1}]}",
            "not json"
    })
    void rejectsInvalidBodies(String body) throws Exception {
        mvc.perform(create(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(service);
    }

    @Test
    void namesTheInvalidField() throws Exception {
        mvc.perform(create("{\"items\":[" + LINE.replace(":2", ":0") + "]}"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("items[0].quantity")));
    }

    @Test
    void requiresAWellFormedIdempotencyKey() throws Exception {
        String body = "{\"items\":[" + LINE + "]}";
        mvc.perform(asCustomer(post("/api/v1/orders")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(asCustomer(post("/api/v1/orders")).header("Idempotency-Key", "short")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void requiresACustomer() throws Exception {
        mvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "page=-1", "page=1001", "page=x"})
    void boundsPaging(String query) throws Exception {
        mvc.perform(asCustomer(get("/api/v1/orders?" + query))).andExpect(status().isBadRequest());
    }

    @Test
    void mapsRefusalsToStatusCodes() throws Exception {
        when(service.get(any(), any())).thenThrow(new OrderException(Reason.NOT_FOUND, "Order not found"));
        mvc.perform(asCustomer(get("/api/v1/orders/" + UUID.randomUUID()))).andExpect(status().isNotFound());

        when(service.place(any(), any(), any()))
                .thenThrow(new OrderException(Reason.IDEMPOTENCY_KEY_REUSED, "Already used"));
        mvc.perform(create("{\"items\":[" + LINE + "]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void hidesUnexpectedErrorDetails() throws Exception {
        when(service.list(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenThrow(new IllegalStateException("secret-detail"));
        mvc.perform(asCustomer(get("/api/v1/orders")))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("secret-detail"))));
    }

    private static MockHttpServletRequestBuilder create(String body) {
        return asCustomer(post("/api/v1/orders")).header("Idempotency-Key", "key-12345")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder asCustomer(MockHttpServletRequestBuilder request) {
        return request.with(jwt().jwt(token -> token.subject(CUSTOMER.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    }
}
