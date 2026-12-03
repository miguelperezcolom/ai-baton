package io.mateu.baton.commons.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TokenVerifierTest {

    static final RSAKey KEY = generate("k1");
    static final RSAKey OTHER = generate("k2");
    static final String ISSUER = "http://localhost:8180/realms/baton";

    static RSAKey generate(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String token(RSAKey key, String issuer, Date expiry, Map<String, Object> extra) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject("u-1").issuer(issuer).expirationTime(expiry)
                .claim("preferred_username", "ada");
        extra.forEach(claims::claim);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID())
                .type(JOSEObjectType.JWT).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return "Bearer " + jwt.serialize();
    }

    TokenVerifier verifier(String rolesClaim) {
        return new TokenVerifier(new TokenVerifier.Settings(ISSUER, "unused", null, rolesClaim, null),
                new ImmutableJWKSet<>(new JWKSet(KEY.toPublicJWK())));
    }

    Date inAnHour() {
        return new Date(System.currentTimeMillis() + 3_600_000);
    }

    @Test
    void readsTheCallerOfAValidToken() throws Exception {
        var caller = verifier(null).verify(token(KEY, ISSUER, inAnHour(),
                Map.of("realm_access", Map.of("roles", List.of("baton-admin", "user")), "tenant", "acme")));

        assertEquals("u-1", caller.subject());
        assertEquals("ada", caller.username());
        assertEquals(List.of("baton-admin", "user"), caller.roles());
        assertEquals("acme", caller.tenant());
        assertTrue(caller.hasAnyRole(List.of("nope", "user")));
        assertFalse(caller.hasAnyRole(List.of("nope")));
    }

    @Test
    void readsRolesFromAnotherClaim() throws Exception {
        var caller = verifier("groups").verify(token(KEY, ISSUER, inAnHour(), Map.of("groups", List.of("ops"))));
        assertEquals(List.of("ops"), caller.roles());
    }

    @Test
    void refusesATokenSignedByAnotherKey() throws Exception {
        var forged = token(OTHER, ISSUER, inAnHour(), Map.of());
        assertThrows(TokenVerifier.InvalidTokenException.class, () -> verifier(null).verify(forged));
    }

    @Test
    void refusesAnExpiredToken() throws Exception {
        var expired = token(KEY, ISSUER, new Date(System.currentTimeMillis() - 3_600_000), Map.of());
        assertThrows(TokenVerifier.InvalidTokenException.class, () -> verifier(null).verify(expired));
    }

    @Test
    void refusesAnotherIssuer() throws Exception {
        var foreign = token(KEY, "https://evil.example/realms/x", inAnHour(), Map.of());
        assertThrows(TokenVerifier.InvalidTokenException.class, () -> verifier(null).verify(foreign));
    }

    @Test
    void anUnsignedOrMissingTokenIsAnonymousWhenAsked() {
        assertTrue(verifier(null).verifyOrAnonymous(null).isAnonymous());
        assertTrue(verifier(null).verifyOrAnonymous("Bearer a.b.c").isAnonymous());
    }

    @Test
    void unconfiguredNeverVerifies() {
        var unconfigured = new TokenVerifier(new TokenVerifier.Settings(null, null, null, null, null));
        assertFalse(unconfigured.configured());
        assertThrows(TokenVerifier.InvalidTokenException.class, () -> unconfigured.verify("Bearer x"));
    }

    @Test
    void serviceTokenIsClosedWhenUnset() {
        assertFalse(new ServiceToken("").matches(""));
        assertFalse(new ServiceToken(null).matches(null));
        assertTrue(new ServiceToken("s3cret").matches("s3cret"));
        assertFalse(new ServiceToken("s3cret").matches("s3cre"));
    }
}
