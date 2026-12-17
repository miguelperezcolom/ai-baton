package io.mateu.baton.commons.security;

import com.nimbusds.jose.util.JSONObjectUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OAuth 2.0 Token Exchange (RFC 8693): a caller's access token, traded at the identity provider
 * for one meant for a single audience, so what Baton passes on acts for the same person but is
 * accepted only by that one service, and is useless anywhere else.
 *
 * <p>Baton authenticates to the provider as a confidential client ({@link Client}): the provider
 * decides whether that client may exchange that token for that audience (in Keycloak, standard
 * token exchange on the client, the subject token's audience including the client, and the target
 * client in reach of its scopes).
 *
 * <p>Exchanged tokens are cached until shortly before they expire, keyed by a hash of the subject
 * token (never the token itself) and the target. The cache is bounded; expired entries go first.
 */
public class TokenExchanger {

    public static final String GRANT = "urn:ietf:params:oauth:grant-type:token-exchange";
    public static final String ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token";
    /** A subject token that is a JWT but not an access token: EventConductor's task assertion. */
    public static final String JWT = "urn:ietf:params:oauth:token-type:jwt";
    private static final Duration EARLY_RENEWAL = Duration.ofSeconds(30);
    private static final int MAX_CACHED = 10_000;

    /** The client Baton exchanges as. */
    public record Client(String tokenUrl, String clientId, String clientSecret) {
        public Client {
            Objects.requireNonNull(tokenUrl, "tokenUrl");
            Objects.requireNonNull(clientId, "clientId");
        }
    }

    /** What the provider answered with nothing to pass on: refused, unreachable, or no token. */
    public static class ExchangeException extends RuntimeException {
        public ExchangeException(String message) {
            super(message);
        }
    }

    private record Cached(String token, Instant renewAt) {
    }

    private final HttpClient http;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public TokenExchanger() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), Clock.systemUTC());
    }

    public TokenExchanger(HttpClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    /**
     * {@code authorization} (a {@code Bearer} header value, or the bare token) exchanged for a token
     * for {@code audience}, as an {@code Authorization} header value.
     *
     * @param scope optional, space-separated: narrows what the new token may do
     * @throws ExchangeException when there is no token to exchange or the provider gives none back
     */
    public String exchange(Client client, String authorization, String audience, String scope) {
        return exchange(client, authorization, ACCESS_TOKEN, audience, scope);
    }

    /**
     * As {@link #exchange(Client, String, String, String)}, for a subject token of another type
     * ({@link #JWT} for an EventConductor task assertion: a durable workflow acting for the person who
     * started the process, long after that person's own token expired).
     */
    public String exchange(Client client, String authorization, String subjectTokenType, String audience, String scope) {
        var subject = bare(authorization);
        if (subject == null) {
            throw new ExchangeException("There is no caller token to exchange.");
        }
        var key = key(client, subject + "\u0000" + subjectTokenType, audience, scope);
        var cached = cache.get(key);
        var now = clock.instant();
        if (cached != null && now.isBefore(cached.renewAt())) {
            return "Bearer " + cached.token();
        }
        var fresh = request(client, subject, subjectTokenType, audience, scope);
        if (cache.size() >= MAX_CACHED) {
            cache.values().removeIf(c -> !now.isBefore(c.renewAt()));
            if (cache.size() >= MAX_CACHED) {
                cache.clear();
            }
        }
        cache.put(key, fresh);
        return "Bearer " + fresh.token();
    }

    private Cached request(Client client, String subject, String subjectTokenType, String audience, String scope) {
        var form = new StringBuilder("grant_type=").append(encode(GRANT))
                .append("&subject_token=").append(encode(subject))
                .append("&subject_token_type=").append(encode(subjectTokenType))
                .append("&requested_token_type=").append(encode(ACCESS_TOKEN))
                .append("&client_id=").append(encode(client.clientId()))
                .append("&client_secret=").append(encode(client.clientSecret()));
        if (audience != null && !audience.isBlank()) {
            form.append("&audience=").append(encode(audience));
        }
        if (scope != null && !scope.isBlank()) {
            form.append("&scope=").append(encode(scope));
        }
        HttpResponse<String> response;
        try {
            response = http.send(HttpRequest.newBuilder(URI.create(client.tokenUrl()))
                            .timeout(Duration.ofSeconds(15))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExchangeException("Interrupted while exchanging the token.");
        } catch (Exception e) {
            throw new ExchangeException("The identity provider could not be reached to exchange the token: "
                    + e.getMessage());
        }
        if (response.statusCode() / 100 != 2) {
            throw new ExchangeException("The identity provider refused to exchange the token for '" + audience
                    + "' (HTTP " + response.statusCode() + errorOf(response.body()) + ").");
        }
        try {
            var body = JSONObjectUtils.parse(response.body());
            var token = JSONObjectUtils.getString(body, "access_token");
            if (token == null || token.isBlank()) {
                throw new ExchangeException("The identity provider answered the exchange without an access token.");
            }
            var expiresIn = body.get("expires_in") instanceof Number n ? n.longValue() : 60L;
            var lifetime = Duration.ofSeconds(Math.max(0, expiresIn)).minus(EARLY_RENEWAL);
            return new Cached(token, clock.instant().plus(lifetime.isNegative() ? Duration.ZERO : lifetime));
        } catch (java.text.ParseException e) {
            throw new ExchangeException("The identity provider's answer to the exchange is not JSON.");
        }
    }

    private static String errorOf(String body) {
        try {
            var error = JSONObjectUtils.getString(JSONObjectUtils.parse(body), "error_description");
            return error == null ? "" : ": " + error;
        } catch (Exception e) {
            return "";
        }
    }

    private static String bare(String authorization) {
        if (authorization == null || authorization.isBlank()) {
            return null;
        }
        var value = authorization.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
        }
        return value.isEmpty() ? null : value;
    }

    private static String key(Client client, String subject, String audience, String scope) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var part : new String[]{client.tokenUrl(), client.clientId(), subject, audience, scope}) {
                digest.update((part == null ? "" : part).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
