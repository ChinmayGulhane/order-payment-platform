package com.example.shop.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

@RestControllerAdvice
class GatewayErrors {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrors.class);

    @ExceptionHandler
    ProblemDetail serviceUnreachable(ResourceAccessException e) {
        log.error("A service is unreachable", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Please try again shortly");
    }

    /** For example, the Keycloak session ended, so the token can no longer be refreshed. */
    @ExceptionHandler
    ProblemDetail loginExpired(ClientAuthorizationException e) {
        log.info("Token could not be refreshed: {}", e.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Please log in again");
    }
}
