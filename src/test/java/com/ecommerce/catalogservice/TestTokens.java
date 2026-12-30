package com.ecommerce.catalogservice;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Signs RS256 tokens shaped like Keycloak's (iss, sub, realm_access.roles, scope), with a key made for the test run.
 * The service under test trusts only {@link #PUBLIC_KEY}, the way it trusts only Keycloak's realm keys in real use.
 * Same shapes as the api-gateway's TestTokens.
 */
public final class TestTokens {

    public static final String ISSUER = "http://localhost:8180/realms/shop";
    public static final String CUSTOMER_SUB = "7f6c1a52-0d2b-4a4e-9a51-3c1f0c8f1a11";
    public static final String ADMIN_SUB = "2b1d9e3c-6a7f-4c55-8e0a-9d4b7c6e5f22";

    private static final KeyPair KEYS = newKeyPair();
    private static final KeyPair OTHER_KEYS = newKeyPair();
    public static final RSAPublicKey PUBLIC_KEY = (RSAPublicKey) KEYS.getPublic();

    private TestTokens() {
    }

    /** A signed-in shopper: only Keycloak's default role. */
    public static String customer(String sub) {
        return token(KEYS, ISSUER, sub, List.of("default-roles-shop"), "openid profile email",
                Instant.now().plusSeconds(900));
    }

    public static String customer() {
        return customer(CUSTOMER_SUB);
    }

    /** A user with the realm role admin. */
    public static String admin() {
        return token(KEYS, ISSUER, ADMIN_SUB, List.of("default-roles-shop", "admin"), "openid profile email",
                Instant.now().plusSeconds(900));
    }

    /** The old way of saying admin: an admin scope such as catalog.admin and no realm role. No longer enough. */
    public static String adminScopeOnly(String scope) {
        return token(KEYS, ISSUER, ADMIN_SUB, List.of("default-roles-shop"), scope, Instant.now().plusSeconds(900));
    }

    public static String expired() {
        return token(KEYS, ISSUER, CUSTOMER_SUB, List.of("default-roles-shop"), "openid",
                Instant.now().minusSeconds(600));
    }

    public static String otherIssuer() {
        return token(KEYS, "http://localhost:8180/realms/other", ADMIN_SUB, List.of("admin"), "openid",
                Instant.now().plusSeconds(900));
    }

    /** Right shape and issuer, but signed by a key the service doesn't trust. */
    public static String forged() {
        return token(OTHER_KEYS, ISSUER, ADMIN_SUB, List.of("admin"), "openid", Instant.now().plusSeconds(900));
    }

    /** The HS256 test token the old local profile accepted. Now refused. */
    public static String oldHs256() {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims(ISSUER, ADMIN_SUB, List.of("admin"),
                "openid", Instant.now().plusSeconds(900)));
        try {
            jwt.sign(new MACSigner("local-dev-secret-change-me-0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private static String token(KeyPair keys, String issuer, String subject, List<String> roles, String scope,
                                Instant expiry) {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(),
                claims(issuer, subject, roles, scope, expiry));
        try {
            jwt.sign(new RSASSASigner(keys.getPrivate()));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private static JWTClaimsSet claims(String issuer, String subject, List<String> roles, String scope, Instant expiry) {
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(expiry.minusSeconds(900)))
                .expirationTime(Date.from(expiry))
                .claim("azp", "shop-poc")
                .claim("scope", scope)
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
