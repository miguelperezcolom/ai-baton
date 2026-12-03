package io.mateu.baton.commons.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

import java.net.MalformedURLException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verifies an OIDC access token — signature against the provider's JWKS, expiry, issuer and,
 * when configured, audience — and reads the caller out of it.
 *
 * <p>Every Baton service that takes a person's token verifies it itself. There is no gateway that
 * did it first: a service that trusted an unverified token would trust anyone who can reach it.
 *
 * <p>Roles are read from a claim path ({@code realm_access.roles} for Keycloak, {@code roles} or
 * {@code groups} for most other providers), so the provider is a configuration choice, not a
 * dependency.
 */
public final class TokenVerifier {

    /** Thrown for a token that is missing, malformed, expired or signed by someone else. */
    public static final class InvalidTokenException extends RuntimeException {
        public InvalidTokenException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record Settings(String issuer, String jwksUri, String audience, String rolesClaim,
                           String tenantClaim) {
        public Settings {
            rolesClaim = blank(rolesClaim) ? "realm_access.roles" : rolesClaim;
            tenantClaim = blank(tenantClaim) ? "tenant" : tenantClaim;
        }

        /** Verification needs at least where the keys are. */
        public boolean configured() {
            return !blank(jwksUri);
        }
    }

    private final Settings settings;
    private final DefaultJWTProcessor<SecurityContext> processor;

    public TokenVerifier(Settings settings) {
        this(settings, settings.configured() ? remoteKeys(settings.jwksUri()) : null);
    }

    private static JWKSource<SecurityContext> remoteKeys(String jwksUri) {
        try {
            return JWKSourceBuilder.create(URI.create(jwksUri).toURL()).retrying(true).build();
        } catch (MalformedURLException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Not a JWKS URL: " + jwksUri, e);
        }
    }

    /** With the keys supplied directly — for tests, or a provider whose keys are not served over HTTP. */
    public TokenVerifier(Settings settings, JWKSource<SecurityContext> keys) {
        this.settings = settings;
        if (keys == null) {
            this.processor = null;
            return;
        }
        var processor = new DefaultJWTProcessor<SecurityContext>();
        processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(
                JOSEObjectType.JWT, new JOSEObjectType("at+jwt"), null));
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(
                Set.of(JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512,
                        JWSAlgorithm.ES256, JWSAlgorithm.ES384, JWSAlgorithm.PS256),
                keys));
        var exact = new JWTClaimsSet.Builder();
        if (!blank(settings.issuer())) {
            exact.issuer(settings.issuer());
        }
        processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                blank(settings.audience()) ? null : settings.audience(),
                exact.build(),
                new HashSet<>(List.of("sub", "exp"))));
        this.processor = processor;
    }

    public boolean configured() {
        return processor != null;
    }

    /**
     * The caller of an {@code Authorization} header value ({@code Bearer …}).
     *
     * @throws InvalidTokenException when there is a token and it does not verify, or when there
     *                               is none at all
     */
    public Caller verify(String authorizationHeader) {
        if (processor == null) {
            throw new InvalidTokenException("Token verification is not configured", null);
        }
        if (authorizationHeader == null || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new InvalidTokenException("No bearer token", null);
        }
        try {
            var claims = processor.process(authorizationHeader.substring(7).trim(), null);
            return callerOf(claims.getClaims());
        } catch (Exception e) {
            throw new InvalidTokenException("Invalid token: " + e.getMessage(), e);
        }
    }

    /** As {@link #verify}, but anonymous instead of an exception when there is no valid token. */
    public Caller verifyOrAnonymous(String authorizationHeader) {
        try {
            return verify(authorizationHeader);
        } catch (InvalidTokenException e) {
            return Caller.anonymous();
        }
    }

    Caller callerOf(Map<String, Object> claims) {
        var subject = string(claims.get("sub"));
        var username = string(claims.get("preferred_username"));
        return new Caller(subject, username == null ? subject : username,
                roles(claims), string(path(claims, settings.tenantClaim())), claims);
    }

    private List<String> roles(Map<String, Object> claims) {
        var value = path(claims, settings.rolesClaim());
        var roles = new ArrayList<String>();
        if (value instanceof List<?> list) {
            list.forEach(r -> roles.add(String.valueOf(r)));
        } else if (value instanceof String s && !s.isBlank()) {
            for (var r : s.split("[ ,]+")) {
                roles.add(r);
            }
        }
        return roles;
    }

    @SuppressWarnings("unchecked")
    private static Object path(Map<String, Object> claims, String dotted) {
        Object current = claims;
        for (var part : dotted.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = ((Map<String, Object>) map).get(part);
        }
        return current;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
