package com.example.shop.gateway;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration
class SecurityConfiguration {

    @Bean
    SecurityFilterChain security(HttpSecurity http, ClientRegistrationRepository clients,
                                 OAuth2AuthorizationRequestResolver authorizationRequests, RateLimiter limiter,
                                 @Value("${shop.requests-per-minute}") int limit) throws Exception {
        return http
                // The browser attaches the session cookie by itself, so changes must also prove they came from our page.
                .csrf(CsrfConfigurer::spa)
                .authorizeHttpRequests(requests -> requests
                        // Otherwise the error page is refused too, and a 429 or 403 reaches visitors as a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/products", "/api/me", "/actuator/health/**")
                        .permitAll()
                        // Any logged-in user may pass. The services decide what each role can do.
                        .requestMatchers("/api/v1/orders/**", "/api/v1/admin/orders", "/api/v1/payments/**")
                        .authenticated()
                        .anyRequest().denyAll())
                .oauth2Login(login -> login
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(authorizationRequests))
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/?login=failed"))
                .logout(logout -> logout.logoutSuccessHandler(new JsonLogout(clients)))
                // The UI decides when to show a login page, so API calls get a 401 instead of a redirect.
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new RateLimitFilter(limiter, limit), AuthorizationFilter.class)
                .build();
    }
}
