package com.example.shop.gateway;

import java.util.Collection;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController {

    /** Only for choosing which menus to show. The services enforce the real rules. */
    record Me(boolean loggedIn, String name, boolean admin, boolean usedMfa) {
    }

    @GetMapping("/api/me")
    Me me(@AuthenticationPrincipal OidcUser user) {
        if (user == null) return new Me(false, null, false, false);
        var access = user.getClaimAsMap("realm_access");
        boolean admin = access != null && access.get("roles") instanceof Collection<?> roles && roles.contains("admin");
        return new Me(true, user.getPreferredUsername(), admin, "mfa".equals(user.getClaimAsString("acr")));
    }
}
