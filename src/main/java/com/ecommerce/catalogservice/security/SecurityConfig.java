package com.ecommerce.catalogservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Browsing is public: GET /products, /products/{id}, /search and /stock need no token, so guests can shop before
 * they log in. Changing items, prices or stock needs an access token from the auth service with the
 * catalog.admin scope. Spring checks its signature with the public keys at the auth service's JWKS address
 * (spring.security.oauth2.resourceserver.jwt.jwk-set-uri), picking the key by the token's kid.
 */
@Configuration
public class SecurityConfig {

    public static final String ADMIN_AUTHORITY = "SCOPE_catalog.admin";

    static final RequestMatcher PUBLIC_READS = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/products"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/products/*"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/search"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/stock"));

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.POST, "/products").hasAuthority(ADMIN_AUTHORITY)
                        .requestMatchers(HttpMethod.PUT, "/products/*").hasAuthority(ADMIN_AUTHORITY)
                        .requestMatchers(HttpMethod.PATCH, "/products/*/stock").hasAuthority(ADMIN_AUTHORITY)
                        .requestMatchers(HttpMethod.POST, "/admin/**").hasAuthority(ADMIN_AUTHORITY)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(publicReadsIgnoreTokens())
                        .jwt(Customizer.withDefaults()));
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

    /**
     * Local development only: accept HS256 tokens signed with a shared secret, so you can run the service and the
     * Postman collection without an auth service. Never enable the "local" profile in EKS.
     */
    @Bean
    @Profile("local")
    JwtDecoder localJwtDecoder(@Value("${app.security.local-hmac-secret}") String secret) {
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }
}
