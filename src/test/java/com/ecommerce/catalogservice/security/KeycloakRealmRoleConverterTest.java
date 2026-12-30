package com.ecommerce.catalogservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KeycloakRealmRoleConverterTest {

    private final KeycloakRealmRoleConverter converter = new KeycloakRealmRoleConverter();

    private static Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject("user-1")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
    }

    private List<String> authorities(Jwt jwt) {
        return converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();
    }

    @Test
    void realmRolesBecomeSpringRoles() {
        Jwt token = jwt().claim("realm_access", Map.of("roles", List.of("admin", "default-roles-shop"))).build();
        assertThat(authorities(token)).contains("ROLE_admin", "ROLE_default-roles-shop");
    }

    @Test
    void scopesAreKept() {
        Jwt token = jwt().claim("scope", "openid profile").claim("realm_access", Map.of("roles", List.of("admin"))).build();
        assertThat(authorities(token)).containsExactlyInAnyOrder("SCOPE_openid", "SCOPE_profile", "ROLE_admin");
    }

    @Test
    void noRealmAccessMeansNoRoles() {
        assertThat(authorities(jwt().claim("scope", "openid").build())).containsExactly("SCOPE_openid");
    }

    @Test
    void oddShapesAreIgnored() {
        assertThat(authorities(jwt().claim("realm_access", Map.of("roles", "admin")).build())).isEmpty();
        assertThat(authorities(jwt().claim("realm_access", Map.of("roles", List.of("", 7))).build())).isEmpty();
    }
}
