package io.mateu.baton.controlplane.domain.aggregates.shared.vo;

import java.net.URI;

/**
 * An absolute http(s) URL, validated once.
 *
 * <p>Shared rather than owned by one aggregate: an MCP server's endpoint, an API's base url and
 * the location of an OpenAPI document are the same concept with the same invariant, and three
 * copies of this validation would be three chances to let one of them through.
 *
 * <p>Validated as an absolute http(s) URI at construction rather than when something tries to
 * connect, because the alternative is a catalogue entry that looks fine in a listing and fails
 * only inside an agent's prompt, minutes later, as a tool that is quietly missing.
 */
public record Endpoint(String value) {
    public Endpoint {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A URL is required");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Not a valid URL: " + value);
        }
        if (!uri.isAbsolute() || uri.getHost() == null) {
            throw new IllegalArgumentException("A URL must be absolute and name a host: " + value);
        }
        var scheme = uri.getScheme().toLowerCase();
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("Only http and https are supported: " + value);
        }
    }

    /** For the URLs that are optional: blank means "not given", anything else must be valid. */
    public static Endpoint ofNullable(String value) {
        return value == null || value.isBlank() ? null : new Endpoint(value.trim());
    }

    @Override public String toString() { return value; }
}
