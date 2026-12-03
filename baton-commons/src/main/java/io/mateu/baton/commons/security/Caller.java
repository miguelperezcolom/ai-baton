package io.mateu.baton.commons.security;

import java.util.List;
import java.util.Map;

/**
 * Who is calling, as a verified token says.
 *
 * @param subject  the token's {@code sub}; null when anonymous
 * @param username {@code preferred_username}, or the subject when there is none
 * @param roles    the roles read from the configured claim (Keycloak's {@code realm_access.roles} by default)
 * @param tenant   the configured tenant claim, or null when the provider does not mint one
 * @param claims   every claim, for a caller that needs one this record does not name
 */
public record Caller(String subject, String username, List<String> roles, String tenant,
                     Map<String, Object> claims) {

    public Caller {
        roles = roles == null ? List.of() : List.copyOf(roles);
        claims = claims == null ? Map.of() : Map.copyOf(claims);
    }

    public static Caller anonymous() {
        return new Caller(null, null, List.of(), null, Map.of());
    }

    public boolean isAnonymous() {
        return subject == null;
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    /** True when {@code required} is empty, or the caller holds at least one of its roles. */
    public boolean hasAnyRole(List<String> required) {
        return required == null || required.isEmpty() || required.stream().anyMatch(roles::contains);
    }
}
