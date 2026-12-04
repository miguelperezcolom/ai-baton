package io.mateu.baton.apimcp.call;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.apimcp.spec.ResolvedSpec;
import io.mateu.baton.commons.security.TokenExchanger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Works out how one call to a catalogued API authenticates.
 *
 * <p>The catalogue says how (its {@code auth}) and holds the one secret it needs; this turns them
 * into headers, query parameters, cookies or a SOAP UsernameToken. Client-credentials tokens are
 * fetched here and kept until shortly before they expire, so a model calling ten tools in a row
 * costs the identity provider one request, not ten.
 */
@Component
@Slf4j
public class Authenticator {

    /** A token is renewed this long before the identity provider says it expires. */
    private static final Duration EARLY_RENEWAL = Duration.ofSeconds(30);

    private final HttpClient http = HttpClient.newBuilder()
            // HTTP/1.1: an h2c upgrade on plain http makes some servers (old IIS among them) hang up.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper json = new ObjectMapper();
    private final Map<Integer, Token> tokens = new ConcurrentHashMap<>();
    private final Clock clock;
    private final TokenExchanger exchanger = new TokenExchanger();

    public Authenticator() {
        this(Clock.systemUTC());
    }

    Authenticator(Clock clock) {
        this.clock = clock;
    }

    /** Why a call cannot authenticate, worded for the model to pass on. */
    public static class AuthenticationException extends RuntimeException {
        public AuthenticationException(String message) { super(message); }
    }

    private record Token(String value, Instant renewAt) {
    }

    /**
     * @param spec                where the OpenAPI document puts the secret, for FROM_SPEC; null
     *                            for SOAP
     * @param callerAuthorization the Authorization header the MCP client sent, for FORWARD_CALLER
     */
    public Credentials credentialsFor(CataloguedApi api, ResolvedSpec spec,
                                      String callerAuthorization) {
        var auth = api.auth();
        var secret = api.secret();
        return switch (auth.type()) {
            case "NONE" -> Credentials.none();
            case "BEARER" -> requireSecret(api) ? Credentials.header("Authorization",
                    secret.contains(" ") ? secret : "Bearer " + secret) : Credentials.none();
            case "API_KEY" -> {
                if (!requireSecret(api)) {
                    yield Credentials.none();
                }
                yield switch (auth.keyIn() == null ? "HEADER" : auth.keyIn()) {
                    case "QUERY" -> Credentials.query(auth.keyName(), secret);
                    case "COOKIE" -> Credentials.cookie(auth.keyName(), secret);
                    default -> Credentials.header(auth.keyName(), secret);
                };
            }
            case "BASIC" -> Credentials.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((auth.username() + ":" + (secret == null ? "" : secret))
                            .getBytes(StandardCharsets.UTF_8)));
            case "WS_SECURITY" -> Credentials.usernameToken(auth.username(),
                    secret == null ? "" : secret);
            case "OAUTH2_CLIENT_CREDENTIALS" ->
                    Credentials.header("Authorization", "Bearer " + clientCredentialsToken(api));
            case "TOKEN_EXCHANGE" -> {
                try {
                    yield Credentials.header("Authorization", exchanger.exchange(
                            new TokenExchanger.Client(auth.tokenUrl(), auth.clientId(), secret),
                            callerAuthorization, auth.audience(), auth.scope()));
                } catch (TokenExchanger.ExchangeException e) {
                    throw new AuthenticationException(e.getMessage());
                }
            }
            case "FORWARD_CALLER" -> {
                if (callerAuthorization == null || callerAuthorization.isBlank()) {
                    throw new AuthenticationException("This API is called with the caller's own "
                            + "credentials, and the request carried none.");
                }
                yield Credentials.header("Authorization", callerAuthorization);
            }
            default -> spec == null ? Credentials.none()
                    : Credentials.fromSpec(secret, spec.credential());
        };
    }

    /** Drops a cached token, e.g. after the API refused it. */
    public void forget(CataloguedApi api) {
        tokens.remove(tokenKey(api));
    }

    private static boolean requireSecret(CataloguedApi api) {
        if (!api.hasSecret()) {
            throw new AuthenticationException("This API needs a credential and none is stored "
                    + "in the catalogue.");
        }
        return true;
    }

    private String clientCredentialsToken(CataloguedApi api) {
        var key = tokenKey(api);
        var cached = tokens.get(key);
        if (cached != null && clock.instant().isBefore(cached.renewAt())) {
            return cached.value();
        }
        var fresh = requestToken(api);
        tokens.put(key, fresh);
        return fresh.value();
    }

    private static int tokenKey(CataloguedApi api) {
        var auth = api.auth();
        return Objects.hash(auth.tokenUrl(), auth.clientId(), auth.scope(), api.secret());
    }

    private Token requestToken(CataloguedApi api) {
        var auth = api.auth();
        var form = new StringBuilder("grant_type=client_credentials")
                .append("&client_id=").append(encode(auth.clientId()))
                .append("&client_secret=").append(encode(api.secret() == null ? "" : api.secret()));
        if (auth.scope() != null && !auth.scope().isBlank()) {
            form.append("&scope=").append(encode(auth.scope()));
        }
        try {
            var response = http.send(HttpRequest.newBuilder(URI.create(auth.tokenUrl()))
                            .timeout(Duration.ofSeconds(15))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("API {}: the token endpoint answered HTTP {}", api.id(), response.statusCode());
                throw new AuthenticationException("The API's identity provider refused the "
                        + "client credentials (HTTP " + response.statusCode() + ").");
            }
            var body = json.readTree(response.body());
            var token = body.path("access_token").asText(null);
            if (token == null || token.isBlank()) {
                throw new AuthenticationException("The API's identity provider answered without "
                        + "an access token.");
            }
            var expiresIn = body.path("expires_in").asLong(300);
            var lifetime = Duration.ofSeconds(Math.max(0, expiresIn)).minus(EARLY_RENEWAL);
            return new Token(token, clock.instant().plus(lifetime.isNegative() ? Duration.ZERO : lifetime));
        } catch (AuthenticationException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthenticationException("Interrupted while getting a token for the API.");
        } catch (Exception e) {
            log.warn("API {}: no token from {}: {}", api.id(), auth.tokenUrl(), e.toString());
            throw new AuthenticationException("Could not get a token from the API's identity "
                    + "provider: " + e.getMessage());
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
