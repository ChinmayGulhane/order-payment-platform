package com.example.shop.websecurity;

import jakarta.servlet.DispatcherType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Every service checks tokens itself, so getting past the gateway gains an attacker nothing.
 * Spring Boot's settings already make the decoder check signature, issuer, audience and expiry.
 */
public final class TokenSecurity {

    /** Keycloak writes this into tokens after a login with a second factor. */
    public static final String MFA_LEVEL = "mfa";

    private TokenSecurity() {
    }

    public static HttpSecurity withTokens(HttpSecurity http) throws Exception {
        return http
                // Browsers never attach bearer tokens by themselves, so there is no CSRF risk here.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(converter())))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**").permitAll());
    }

    /** The role alone is not enough: this login must also have used a second factor. */
    public static AuthorizationManager<RequestAuthorizationContext> adminWithMfa() {
        AuthorizationManager<RequestAuthorizationContext> usedMfa = (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken token
                        && MFA_LEVEL.equals(token.getToken().getClaimAsString("acr")));
        return AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("ADMIN"), usedMfa);
    }

    private static JwtAuthenticationConverter converter() {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(TokenSecurity::roles);
        return converter;
    }

    private static Collection<GrantedAuthority> roles(Jwt token) {
        Map<String, Object> access = token.getClaimAsMap("realm_access");
        if (access == null || !(access.get("roles") instanceof Collection<?> roles)) return List.of();
        return roles.stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role.toString().toUpperCase()))
                .toList();
    }
}
