package com.ecommerce.catalogservice.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Browsing is public: GET /products, /products/{id}, /search and /stock need no token, so guests can shop before
 * they log in. Changing items, prices or stock needs a Keycloak access token from realm {@code shop} whose user has
 * the realm role {@code admin} ({@code app.security.admin-role}), the same rule as the api-gateway. Spring checks the
 * token's RS256 signature with the realm's public keys (found through
 * {@code spring.security.oauth2.resourceserver.jwt.issuer-uri}, key picked by kid), its expiry, and that {@code iss} is
 * that realm. Realm roles ({@code realm_access.roles}) become {@code ROLE_<role>} and scopes stay
 * {@code SCOPE_<scope>}, see {@link KeycloakRealmRoleConverter}. The old scope {@code catalog.admin} no longer counts.
 */
@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    static final RequestMatcher PUBLIC_READS = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/products"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/products/*"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/search"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/stock"));

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityProperties props) throws Exception {
        String admin = props.adminRole();
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.POST, "/products").hasRole(admin)
                        .requestMatchers(HttpMethod.PUT, "/products/*").hasRole(admin)
                        .requestMatchers(HttpMethod.PATCH, "/products/*/stock").hasRole(admin)
                        .requestMatchers(HttpMethod.POST, "/admin/**").hasRole(admin)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(publicReadsIgnoreTokens())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakAuthenticationConverter())));
        return http.build();
    }

    /**
     * On public reads the token is ignored, so a logged-in customer whose token just expired can still browse
     * instead of getting 401 on a product page.
     */
    static BearerTokenResolver publicReadsIgnoreTokens() {
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request -> PUBLIC_READS.matches(request) ? null : delegate.resolve(request);
    }

    static JwtAuthenticationConverter keycloakAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakRealmRoleConverter());
        return converter;
    }
}
