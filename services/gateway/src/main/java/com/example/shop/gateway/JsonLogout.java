package com.example.shop.gateway;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.util.UrlUtils;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Our session is already gone. The reply tells the UI where to end the Keycloak session too; otherwise the next
 * login on a shared computer would succeed without a password.
 */
class JsonLogout implements LogoutSuccessHandler {

    private final ClientRegistrationRepository clients;
    private final JsonMapper json = JsonMapper.shared();

    record Next(String next) {
    }

    JsonLogout(ClientRegistrationRepository clients) {
        this.clients = clients;
    }

    @Override
    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response,
                                Authentication authentication) throws IOException {
        String next = "/";
        if (authentication != null && authentication.getPrincipal() instanceof OidcUser user) {
            var provider = clients.findByRegistrationId(LoginConfiguration.REGISTRATION).getProviderDetails();
            String home = UriComponentsBuilder.fromUriString(UrlUtils.buildFullRequestUrl(request))
                    .replacePath("/").replaceQuery(null).toUriString();
            next = UriComponentsBuilder
                    .fromUriString(provider.getConfigurationMetadata().get("end_session_endpoint").toString())
                    .queryParam("id_token_hint", "{token}")
                    .queryParam("post_logout_redirect_uri", "{home}")
                    .encode().buildAndExpand(user.getIdToken().getTokenValue(), home).toUriString();
        }
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), new Next(next));
    }
}
