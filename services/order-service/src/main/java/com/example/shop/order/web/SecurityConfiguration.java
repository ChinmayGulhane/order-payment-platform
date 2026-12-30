package com.example.shop.order.web;

import static com.example.shop.websecurity.TokenSecurity.adminWithMfa;
import static com.example.shop.websecurity.TokenSecurity.withTokens;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfiguration {

    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return withTokens(http)
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/v1/admin/**").access(adminWithMfa())
                        .requestMatchers("/api/v1/orders/**").hasRole("CUSTOMER")
                        // A new endpoint stays closed until someone decides who may use it.
                        .anyRequest().denyAll())
                .build();
    }
}
