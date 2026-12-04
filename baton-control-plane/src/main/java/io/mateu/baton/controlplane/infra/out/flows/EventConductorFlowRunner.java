package io.mateu.baton.controlplane.infra.out.flows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.controlplane.application.out.flows.FlowRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs flows through EventConductor's processes API ({@code /workflow/api/processes}).
 *
 * <p>The engine keeps variables as strings; a structured value is sent as is and the engine stores
 * its JSON text. With {@code baton.flows.eventconductor.api-key} set, it goes as {@code X-Api-Key}
 * (the engine's {@code workflow.message-api.api-key}).
 */
@Component
public class EventConductorFlowRunner implements FlowRunner {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String engineUrl;
    private final String apiKey;
    private final String consoleUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public EventConductorFlowRunner(@Value("${baton.flows.eventconductor.url:}") String engineUrl,
                                    @Value("${baton.flows.eventconductor.api-key:}") String apiKey,
                                    @Value("${baton.flows.eventconductor.console-url:}") String consoleUrl) {
        this.consoleUrl = consoleUrl;
        this.engineUrl = engineUrl == null ? "" : engineUrl.replaceAll("/+$", "");
        this.apiKey = apiKey;
    }

    @Override
    public boolean available() {
        return !engineUrl.isBlank();
    }

    @Override
    public String consoleUrl() {
        return consoleUrl;
    }

    @Override
    public Run start(String flowId, String businessKey, Map<String, Object> variables) {
        var body = new LinkedHashMap<String, Object>();
        body.put("definitionId", flowId);
        if (businessKey != null && !businessKey.isBlank()) {
            body.put("businessKey", businessKey);
        }
        body.put("variables", variables == null ? Map.of() : variables);
        try {
            var response = send(request("/workflow/api/processes")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build());
            return switch (response.statusCode()) {
                case 200, 201 -> run(JSON.readTree(response.body()));
                case 202 -> new Run(null, businessKey, "HELD_BACK", null, null, 0);
                default -> throw new IllegalArgumentException("EventConductor did not start it ("
                        + response.statusCode() + "): " + reason(response.body()));
            };
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("EventConductor could not be reached at " + engineUrl + ": "
                    + e.getMessage(), e);
        }
    }

    @Override
    public List<Run> recent(String flowId, int limit) {
        try {
            var response = send(request("/workflow/api/processes?definitionId="
                    + URLEncoder.encode(flowId, StandardCharsets.UTF_8) + "&page=0&size=" + limit).GET().build());
            if (response.statusCode() != 200) {
                throw new IllegalArgumentException("EventConductor did not list the runs ("
                        + response.statusCode() + "): " + reason(response.body()));
            }
            var runs = new ArrayList<Run>();
            for (var process : JSON.readTree(response.body()).path("content")) {
                runs.add(run(process));
            }
            return runs;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("EventConductor could not be reached at " + engineUrl + ": "
                    + e.getMessage(), e);
        }
    }

    private HttpRequest.Builder request(String path) {
        if (!available()) {
            throw new IllegalArgumentException("No EventConductor is configured (baton.flows.eventconductor.url)");
        }
        var builder = HttpRequest.newBuilder(URI.create(engineUrl + path)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("X-Api-Key", apiKey);
        }
        return builder;
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static Run run(JsonNode p) {
        return new Run(text(p, "id"), text(p, "businessKey"), text(p, "status"), text(p, "created"),
                text(p, "finished"), p.path("completionPercentage").asInt(0));
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    /** The engine answers problems as {@code {title, detail}}; else the start of the body. */
    private static String reason(String body) {
        try {
            var node = JSON.readTree(body);
            var detail = node.path("detail").asText(node.path("message").asText(""));
            if (!detail.isBlank()) {
                return detail;
            }
        } catch (Exception notJson) {
            // fall through
        }
        return body == null ? "" : body.length() > 300 ? body.substring(0, 300) + "..." : body;
    }
}
