package io.mateu.baton.apimcp.call;

import io.mateu.baton.apimcp.spec.ResolvedSpec;
import io.mateu.baton.commons.wsdl.SoapCodec;

import java.util.List;
import java.util.Map;

/**
 * What one call carries to authenticate, already worked out: headers, query parameters and
 * cookies to add, and for SOAP a UsernameToken for the envelope's header.
 *
 * <p>Built per call by {@link Authenticator}, because some of it is per call — the caller's own
 * token, a client-credentials token that expires. Never logged: {@link #toString()} says only what
 * kinds of thing it holds.
 */
public record Credentials(List<Map.Entry<String, String>> headers,
                          List<Map.Entry<String, String>> query,
                          List<Map.Entry<String, String>> cookies,
                          SoapCodec.UsernameToken usernameToken) {

    /** These credentials plus one more header: a header the caller asked to pass on, never a secret. */
    public Credentials withHeader(String name, String value) {
        var more = new java.util.ArrayList<>(headers);
        more.add(Map.entry(name, value));
        return new Credentials(List.copyOf(more), query, cookies, usernameToken);
    }

    public static Credentials none() {
        return new Credentials(List.of(), List.of(), List.of(), null);
    }

    public static Credentials header(String name, String value) {
        return new Credentials(List.of(Map.entry(name, value)), List.of(), List.of(), null);
    }

    public static Credentials query(String name, String value) {
        return new Credentials(List.of(), List.of(Map.entry(name, value)), List.of(), null);
    }

    public static Credentials cookie(String name, String value) {
        return new Credentials(List.of(), List.of(), List.of(Map.entry(name, value)), null);
    }

    public static Credentials usernameToken(String username, String password) {
        return new Credentials(List.of(), List.of(), List.of(),
                new SoapCodec.UsernameToken(username, password));
    }

    /**
     * Where the API's own OpenAPI document says the secret goes, with {@code Bearer } in front of
     * a bare token in the Authorization header. A secret with a space in it already names its
     * scheme ("Basic abc") and is sent as it is.
     */
    public static Credentials fromSpec(String secret, ResolvedSpec.CredentialPlacement placement) {
        if (secret == null || secret.isBlank()) {
            return none();
        }
        return switch (placement.kind()) {
            case QUERY -> query(placement.name(), secret);
            case COOKIE -> cookie(placement.name(), secret);
            case HEADER -> header(placement.name(),
                    placement.isAuthorizationHeader() && !secret.contains(" ")
                            ? "Bearer " + secret : secret);
        };
    }

    @Override
    public String toString() {
        return "Credentials[" + headers.size() + " header(s), " + query.size() + " query, "
                + cookies.size() + " cookie(s)" + (usernameToken != null ? ", UsernameToken" : "")
                + "]";
    }
}
