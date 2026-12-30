package com.example.shop.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.removeRequestHeader;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.TokenRelayFilterFunctions.tokenRelay;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.GET;
import static org.springframework.web.servlet.function.RequestPredicates.path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/** An allow-list: a path that is not named here, such as /internal, cannot be reached from outside. */
@Configuration
class Routes {

    /** Public, so no token is attached, and none sent by the caller is passed on. */
    @Bean
    RouterFunction<ServerResponse> products(@Value("${shop.inventory-url}") String inventory) {
        return route("products")
                .route(GET("/api/v1/products"), http())
                .before(uri(inventory))
                .before(removeRequestHeader("Cookie"))
                .before(removeRequestHeader("Authorization"))
                .build();
    }

    /** The session cookie stops here. Services receive only the user's access token. */
    @Bean
    RouterFunction<ServerResponse> orders(@Value("${shop.order-url}") String orders) {
        return route("orders")
                .route(path("/api/v1/orders/**").or(path("/api/v1/admin/orders")), http())
                .before(uri(orders))
                .before(removeRequestHeader("Cookie"))
                .filter(tokenRelay())
                .build();
    }

    @Bean
    RouterFunction<ServerResponse> payments(@Value("${shop.payment-url}") String payments) {
        return route("payments")
                .route(path("/api/v1/payments/**"), http())
                .before(uri(payments))
                .before(removeRequestHeader("Cookie"))
                .filter(tokenRelay())
                .build();
    }
}
