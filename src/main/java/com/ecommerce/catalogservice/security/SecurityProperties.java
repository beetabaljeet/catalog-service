package com.ecommerce.catalogservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param adminRole Keycloak realm role that may create and change products, prices and stock ({@code admin} in realm shop). It
 *                  reaches Spring as {@code ROLE_<adminRole>}.
 */
@ConfigurationProperties("app.security")
public record SecurityProperties(@DefaultValue("admin") String adminRole) {

    /** The Spring authority the admin role becomes, for example {@code ROLE_admin}. */
    public String adminAuthority() {
        return "ROLE_" + adminRole;
    }
}
