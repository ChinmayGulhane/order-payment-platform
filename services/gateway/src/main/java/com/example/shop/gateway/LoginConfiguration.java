package com.example.shop.gateway;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Configuration
class LoginConfiguration {

    static final String REGISTRATION = "shop";

    /**
     * Written out instead of discovered, because the browser and this service reach Keycloak at different addresses,
     * and so the gateway can start before Keycloak does.
     */
    @Bean
    ClientRegistrationRepository clients(@Value("${shop.login.public-url}") String publicUrl,
                                         @Value("${shop.login.internal-url}") String internalUrl,
                                         @Value("${shop.login.client-id}") String clientId,
                                         @Value("${shop.login.client-secret}") String clientSecret) {
        String path = "/protocol/openid-connect";
        return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId(REGISTRATION)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid")
                .issuerUri(publicUrl)
                .authorizationUri(publicUrl + path + "/auth")
                .tokenUri(internalUrl + path + "/token")
                .jwkSetUri(internalUrl + path + "/certs")
                .userNameAttributeName("sub")
                .providerConfigurationMetadata(Map.of("end_session_endpoint", publicUrl + path + "/logout"))
                .build());
    }

    /** Tokens live in the shared session. The default keeps them in one instance's memory, which breaks with two. */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClients() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    /** "?level=mfa" asks Keycloak for a second factor. The order service checks the result, not this request. */
    @Bean
    OAuth2AuthorizationRequestResolver authorizationRequests(ClientRegistrationRepository clients) {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(request -> {
            OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current
                    && "mfa".equals(current.getRequest().getParameter("level"))) {
                request.additionalParameters(parameters -> parameters.put("acr_values", "mfa"));
            }
        });
        return resolver;
    }
}
