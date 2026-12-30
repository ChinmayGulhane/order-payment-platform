package com.example.shop.payment;

import static com.example.shop.websecurity.TokenSecurity.withTokens;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfiguration {

    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return withTokens(http)
                .authorizeHttpRequests(requests -> requests
                        // The provider has no token. WebhookController checks its signature instead.
                        .requestMatchers(HttpMethod.POST, "/webhooks/payments").permitAll()
                        .requestMatchers("/api/v1/payments/**").hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .build();
    }
}
