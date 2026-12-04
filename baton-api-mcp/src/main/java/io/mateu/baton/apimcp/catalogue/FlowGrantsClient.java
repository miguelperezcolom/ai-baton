package io.mateu.baton.apimcp.catalogue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.commons.security.ServiceToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which operations each Baton flow may call through the operations gateway, as the control plane
 * says ({@code GET /internal/flow-operations}): {@code {flowId: ["api/tool"]}}.
 *
 * <p>Read at most every {@code baton.api-mcp.ops.flow-grants.ttl} (default 10 s), so disabling a
 * flow or removing an operation from it cuts its running processes off within that time. When the
 * control plane cannot be read the last answer is kept; when nothing has ever been read every flow
 * is refused — the gateway fails closed.
 */
@Component
@Slf4j
public class FlowGrantsClient {

    private static final TypeReference<Map<String, List<String>>> SHAPE = new TypeReference<>() {
    };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String controlPlaneUrl;
    private final ServiceToken serviceToken;
    private final Duration ttl;
    private final Clock clock;

    private volatile Map<String, Set<String>> grants;
    private volatile Instant readAt = Instant.EPOCH;

    @org.springframework.beans.factory.annotation.Autowired
    public FlowGrantsClient(@Value("${baton.api-mcp.control-plane.url}") String controlPlaneUrl,
                            ServiceToken serviceToken,
                            @Value("${baton.api-mcp.ops.flow-grants.ttl:10s}") Duration ttl) {
        this(controlPlaneUrl, serviceToken, ttl, Clock.systemUTC());
    }

    FlowGrantsClient(String controlPlaneUrl, ServiceToken serviceToken, Duration ttl, Clock clock) {
        this.controlPlaneUrl = controlPlaneUrl.endsWith("/")
                ? controlPlaneUrl.substring(0, controlPlaneUrl.length() - 1) : controlPlaneUrl;
        this.serviceToken = serviceToken;
        this.ttl = ttl;
        this.clock = clock;
    }

    /**
     * The operations ({@code api/tool}) flow {@code flowId} may call; empty when the flow is unknown
     * or disabled, or when no answer has ever come from the control plane.
     */
    public Optional<Set<String>> operationsOf(String flowId) {
        var current = current();
        return current == null ? Optional.empty() : Optional.ofNullable(current.get(flowId));
    }

    private Map<String, Set<String>> current() {
        if (grants == null || Duration.between(readAt, clock.instant()).compareTo(ttl) >= 0) {
            synchronized (this) {
                if (grants == null || Duration.between(readAt, clock.instant()).compareTo(ttl) >= 0) {
                    read();
                }
            }
        }
        return grants;
    }

    /** What the control plane answers, as {@code {flowId: ["api/tool"]}}; protected for tests. */
    protected Map<String, List<String>> fetch() throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create(controlPlaneUrl + "/internal/flow-operations"))
                        .timeout(Duration.ofSeconds(10))
                        .header("Accept", "application/json")
                        .header(ServiceToken.HEADER, serviceToken.value() == null ? "" : serviceToken.value())
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("the control plane answered HTTP " + response.statusCode());
        }
        return json.readValue(response.body(), SHAPE);
    }

    private void read() {
        try {
            grants = fetch().entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> Set.copyOf(e.getValue())));
            readAt = clock.instant();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stale("interrupted");
        } catch (Exception e) {
            stale(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private void stale(String why) {
        if (grants == null) {
            log.warn("The flows' operations cannot be read, so every flow is refused: {}", why);
        } else {
            log.warn("Keeping the flows' operations read at {}: {}", readAt, why);
            // Try again at the next call after a short pause, not on every call.
            readAt = clock.instant().minus(ttl).plusSeconds(2);
        }
    }
}
