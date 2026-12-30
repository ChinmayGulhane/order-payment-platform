package com.example.shop.inventory;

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
                        // The internal price list holds only prices that the public list also shows.
                        .requestMatchers(HttpMethod.GET, "/api/v1/products", "/internal/products").permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
