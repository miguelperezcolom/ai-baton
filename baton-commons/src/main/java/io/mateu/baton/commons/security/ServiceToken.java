package io.mateu.baton.commons.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * The shared secret Baton's own services present to each other on {@code /internal/**}.
 *
 * <p>Those endpoints hand out what a running agent needs, model API keys included, so they are
 * never reachable without it — whatever the network looks like. The value comes from
 * {@code BATON_SERVICE_TOKEN}, the same in every service, and travels as {@link #HEADER}.
 */
public final class ServiceToken {

    public static final String HEADER = "X-Baton-Service-Token";

    private final byte[] expected;

    public ServiceToken(String value) {
        this.expected = value == null || value.isBlank() ? null : value.getBytes(StandardCharsets.UTF_8);
    }

    public boolean configured() {
        return expected != null;
    }

    /** Constant time, and false whenever no token is configured: unset never means open. */
    public boolean matches(String presented) {
        if (expected == null || presented == null) {
            return false;
        }
        return MessageDigest.isEqual(expected, presented.getBytes(StandardCharsets.UTF_8));
    }

    /** The value to send, for a client. */
    public String value() {
        return expected == null ? null : new String(expected, StandardCharsets.UTF_8);
    }
}
