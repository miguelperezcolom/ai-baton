package io.mateu.baton.agent.claudecode;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.agent.config.AgentConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Sends the turns of a Claude Code agent to baton-claude-code, with the caller's own bearer token:
 * that service checks it against the account's owner itself.
 *
 * <p>Two ways, as that service offers them: {@link #call} waits for the whole answer (for
 * {@code /chat} and A2A), {@link #stream} passes each event on as it comes (for {@code /stream}) and
 * can be {@linkplain Run#cancel() cancelled}, which stops Claude Code.
 */
@Component
public class ClaudeCodeClient {

    private static final Logger log = LoggerFactory.getLogger(ClaudeCodeClient.class);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** One event of a turn: {@code started}, {@code text}, {@code tool}, {@code result} or {@code error}. */
    public record Event(String type, JsonNode data) {

        public String text(String field) {
            var value = data == null ? null : data.get(field);
            return value == null || value.isNull() ? "" : value.asText();
        }
    }

    /**
     * How a turn ended. {@code inputTokens} counts cached input too: it is what the turn read.
     * {@code error} with {@code text} saying why when it did not answer.
     */
    public record Answer(String text, boolean error, long inputTokens, long outputTokens, List<String> tools) {

        public long totalTokens() {
            return inputTokens + outputTokens;
        }

        static Answer failure(String text) {
            return new Answer(text, true, 0, 0, List.of());
        }
    }

    /** A turn being streamed. */
    public interface Run {
        /** Stops it: closes the stream and asks baton-claude-code to stop Claude Code. */
        void cancel();
    }

    /** The whole turn, once it ends. Never throws for a refusal: the answer says why. */
    public Answer call(AgentConfig.ClaudeCode target, String authorization, String conversation,
                       String message, String systemPrompt) {
        try {
            var response = http.send(request(target.url() + "/turns", authorization, "application/json",
                            body(conversation, message, systemPrompt)),
                    HttpResponse.BodyHandlers.ofString());
            var node = json.readTree(response.body());
            if (response.statusCode() / 100 != 2) {
                return Answer.failure(problem(node, response.statusCode()));
            }
            var tools = new ArrayList<String>();
            node.path("tools").forEach(t -> tools.add(t.asText()));
            var usage = node.path("usage");
            return new Answer(node.path("text").asText(""), node.path("error").asBoolean(false),
                    input(usage), usage.path("outputTokens").asLong(0), tools);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Answer.failure("Interrupted while Claude Code was working.");
        } catch (Exception e) {
            log.warn("baton-claude-code could not be reached at {}: {}", target.url(), e.toString());
            return Answer.failure("Claude Code could not be reached: " + e.getMessage());
        }
    }

    /**
     * Streams the turn on the calling thread, passing every event to {@code events}, and answers
     * how it ended. {@code started} receives the {@link Run} before the first event, so the caller
     * can cancel it from another thread.
     */
    public Answer stream(AgentConfig.ClaudeCode target, String authorization, String conversation, String message,
                         String systemPrompt, Consumer<Run> started, Consumer<Event> events) {
        var cancelled = new AtomicBoolean();
        var lines = new Stream[1];
        Run run = () -> {
            if (cancelled.getAndSet(true)) {
                return;
            }
            var open = lines[0];
            if (open != null) {
                open.close();
            }
            cancel(target, authorization, conversation);
        };
        started.accept(run);
        try {
            var response = http.send(request(target.url() + "/turns", authorization, "text/event-stream",
                    body(conversation, message, systemPrompt)), HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() / 100 != 2) {
                String body;
                try (var all = response.body()) {
                    body = String.join("\n", all.toList());
                }
                return Answer.failure(problem(readOrNull(body), response.statusCode()));
            }
            Answer end = null;
            var tools = new ArrayList<String>();
            try (Stream<String> body = response.body()) {
                lines[0] = body;
                if (cancelled.get()) {
                    return Answer.failure("Cancelled.");
                }
                var name = new String[]{"message"};
                var data = new StringBuilder();
                for (var it = body.iterator(); it.hasNext(); ) {
                    var line = it.next();
                    if (line.isEmpty()) {
                        if (!data.isEmpty()) {
                            var event = new Event(name[0], readOrNull(data.toString()));
                            if ("tool".equals(event.type())) {
                                tools.add(event.text("summary"));
                            }
                            if ("result".equals(event.type())) {
                                end = new Answer(event.text("text"), event.data().path("error").asBoolean(false),
                                        input(event.data().path("usage")),
                                        event.data().path("usage").path("outputTokens").asLong(0), List.copyOf(tools));
                            } else if ("error".equals(event.type())) {
                                end = Answer.failure(event.text("message"));
                            }
                            events.accept(event);
                        }
                        name[0] = "message";
                        data.setLength(0);
                    } else if (line.startsWith("event:")) {
                        name[0] = line.substring(6).strip();
                    } else if (line.startsWith("data:")) {
                        if (!data.isEmpty()) {
                            data.append('\n');
                        }
                        data.append(line.substring(5).startsWith(" ") ? line.substring(6) : line.substring(5));
                    }
                }
            } catch (RuntimeException e) {
                if (!cancelled.get()) {
                    throw e;
                }
            }
            if (cancelled.get()) {
                return Answer.failure("Cancelled.");
            }
            return end != null ? end : Answer.failure("Claude Code ended without an answer.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            run.cancel();
            return Answer.failure("Interrupted while Claude Code was working.");
        } catch (IOException e) {
            if (cancelled.get()) {
                return Answer.failure("Cancelled.");
            }
            log.warn("baton-claude-code could not be reached at {}: {}", target.url(), e.toString());
            return Answer.failure("Claude Code could not be reached: " + e.getMessage());
        }
    }

    private void cancel(AgentConfig.ClaudeCode target, String authorization, String conversation) {
        try {
            http.sendAsync(request(target.url() + "/conversations/"
                            + URLEncoder.encode(conversation, StandardCharsets.UTF_8).replace("+", "%20") + "/cancel",
                    authorization, "application/json", "{}"), HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            log.debug("Cancel of a Claude Code turn could not be sent: {}", e.toString());
        }
    }

    private HttpRequest request(String url, String authorization, String accept, String body) {
        var builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null && !authorization.isBlank()) {
            builder.header("Authorization", authorization);
        }
        return builder.build();
    }

    private String body(String conversation, String message, String systemPrompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("conversation", conversation);
        body.put("message", message);
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            body.put("systemPrompt", systemPrompt);
        }
        try {
            return json.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long input(JsonNode usage) {
        return usage.path("inputTokens").asLong(0) + usage.path("cacheReadInputTokens").asLong(0)
                + usage.path("cacheCreationInputTokens").asLong(0);
    }

    private JsonNode readOrNull(String text) {
        try {
            return json.readTree(text);
        } catch (Exception e) {
            return json.getNodeFactory().textNode(text);
        }
    }

    private static String problem(JsonNode node, int status) {
        // A refusal says {"error": "why"}; a turn that failed says {"error": true, "text": "why"}.
        if (node != null && node.path("error").isTextual()) {
            return node.get("error").asText();
        }
        if (node != null && node.hasNonNull("text")) {
            return node.get("text").asText();
        }
        return "Claude Code answered HTTP " + status + ".";
    }
}
