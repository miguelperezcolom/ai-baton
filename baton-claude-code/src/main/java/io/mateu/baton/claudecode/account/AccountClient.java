package io.mateu.baton.claudecode.account;

import io.mateu.baton.commons.security.ServiceToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads one account from the control plane's {@code /internal/claude-code-accounts/{id}}, with the
 * service token.
 *
 * <p>Cached for {@code ttl}, so a token replaced or an account disabled in the console takes
 * effect within that time. When the control plane cannot be reached, the last good answer is used
 * (a control plane restart must not stop a conversation); when it answers that the account cannot
 * run (409, 404), that answer wins at once and the cached copy is dropped.
 */
@Component
@Slf4j
public class AccountClient {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // A field the control plane does not send yet reads as its default, not as a failure.
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private final String controlPlaneUrl;
    private final ServiceToken serviceToken;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Account account, Instant at) {
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AccountClient(@Value("${baton.claude-code.control-plane.url}") String controlPlaneUrl,
                         ServiceToken serviceToken,
                         @Value("${baton.claude-code.accounts.ttl:30s}") Duration ttl) {
        this(controlPlaneUrl, serviceToken, ttl, Clock.systemUTC());
    }

    AccountClient(String controlPlaneUrl, ServiceToken serviceToken, Duration ttl, Clock clock) {
        this.controlPlaneUrl = controlPlaneUrl.replaceAll("/+$", "");
        this.serviceToken = serviceToken;
        this.ttl = ttl;
        this.clock = clock;
    }

    /**
     * The account, ready to run.
     *
     * @throws AccountUnavailableException with the control plane's reason when it cannot run, or
     *         when it was never read and the control plane cannot be reached
     */
    public Account get(String id) {
        var cached = cache.get(id);
        if (cached != null && cached.at().plus(ttl).isAfter(clock.instant())) {
            return cached.account();
        }
        try {
            var response = http.send(HttpRequest.newBuilder(URI.create(controlPlaneUrl
                            + "/internal/claude-code-accounts/" + URLEncoder.encode(id, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header(ServiceToken.HEADER, serviceToken.value() == null ? "" : serviceToken.value())
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                var account = json.readValue(response.body(), Account.class);
                cache.put(id, new Cached(account, clock.instant()));
                return account;
            }
            if (response.statusCode() == 409 || response.statusCode() == 404) {
                cache.remove(id);
                throw new AccountUnavailableException(reason(response.body())
                        .orElse("Claude Code account '" + id + "' cannot run"));
            }
            return stale(id, cached, "the control plane answered HTTP " + response.statusCode());
        } catch (AccountUnavailableException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return stale(id, cached, "interrupted");
        } catch (Exception e) {
            return stale(id, cached, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private Account stale(String id, Cached cached, String why) {
        if (cached == null) {
            throw new AccountUnavailableException("Claude Code account '" + id
                    + "' could not be read from the control plane: " + why);
        }
        log.warn("Using the copy of Claude Code account {} read at {}: {}", id, cached.at(), why);
        return cached.account();
    }

    private Optional<String> reason(String body) {
        try {
            var node = json.readTree(body);
            return node.hasNonNull("reason") ? Optional.of(node.get("reason").asString()) : Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public static class AccountUnavailableException extends RuntimeException {
        public AccountUnavailableException(String message) {
            super(message);
        }
    }
}
