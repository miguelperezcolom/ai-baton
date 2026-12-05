package io.mateu.baton.agent.claudecode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.agent.config.AgentConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The chat's commands for background tasks of a Claude Code agent. A message that is one of them
 * is answered here and never reaches Claude Code as a prompt:
 *
 * <ul>
 *   <li>{@code /task <what to do>}: queues it; it runs whether or not anyone is still connected;</li>
 *   <li>{@code /tasks}: the latest tasks and what each is doing;</li>
 *   <li>{@code /tasks <id>}: one task, with its result;</li>
 *   <li>{@code /cancel <id>}: cancels one waiting, or stops one running.</li>
 * </ul>
 */
@Component
public class ClaudeCodeTasks {

    private static final Logger log = LoggerFactory.getLogger(ClaudeCodeTasks.class);
    private static final Pattern TASK = Pattern.compile("(?s)^/task\\s+(.+)$");
    private static final Pattern TASKS = Pattern.compile("^/tasks(?:\\s+([A-Za-z0-9-]+))?\\s*$");
    private static final Pattern CANCEL = Pattern.compile("^/cancel\\s+([A-Za-z0-9-]+)\\s*$");
    private static final int LISTED = 10;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();

    /** Whether the message is one of the commands, before anything is sent. */
    public static boolean isCommand(String message) {
        var m = message == null ? "" : message.strip();
        return TASK.matcher(m).matches() || TASKS.matcher(m).matches() || CANCEL.matcher(m).matches()
                || m.equals("/task");
    }

    /** The answer to the command, or empty when the message is not one. */
    public Optional<String> handle(AgentConfig config, String authorization, String message) {
        if (config.claudeCode() == null || !isCommand(message)) {
            return Optional.empty();
        }
        var m = message.strip();
        var base = config.claudeCode().url() + "/tasks";
        try {
            var task = TASK.matcher(m);
            if (task.matches()) {
                var body = new LinkedHashMap<String, Object>();
                body.put("message", task.group(1).strip());
                body.put("systemPrompt", config.systemPrompt());
                body.put("agentId", config.agentId());
                if (config.llm() != null) {
                    body.put("llmId", config.llm().id());
                    body.put("model", config.llm().model());
                }
                var node = send("POST", base, authorization, json.writeValueAsString(body));
                if (node.problem() != null) {
                    return Optional.of(node.problem());
                }
                var t = node.body();
                int ahead = t.path("ahead").asInt(0);
                return Optional.of("Queued task `" + t.path("id").asText() + "`: " + t.path("title").asText() + "\n\n"
                        + (ahead == 0 ? "It starts now" : ahead + (ahead == 1 ? " task is" : " tasks are")
                        + " ahead of it") + ", and it keeps going even if you close this chat. "
                        + "`/tasks " + t.path("id").asText() + "` shows how it goes; `/cancel "
                        + t.path("id").asText() + "` stops it.");
            }
            if (m.equals("/task")) {
                return Optional.of("Say what to do: `/task run the tests and fix what fails`.");
            }
            var tasks = TASKS.matcher(m);
            if (tasks.matches()) {
                if (tasks.group(1) != null) {
                    var node = send("GET", base + "/" + tasks.group(1), authorization, null);
                    return Optional.of(node.problem() != null ? node.problem() : detail(node.body()));
                }
                var node = send("GET", base, authorization, null);
                return Optional.of(node.problem() != null ? node.problem() : list(node.body()));
            }
            var cancel = CANCEL.matcher(m);
            if (cancel.matches()) {
                var node = send("POST", base + "/" + cancel.group(1) + "/cancel", authorization, "{}");
                if (node.problem() != null) {
                    return Optional.of(node.problem());
                }
                var state = node.body().path("state").asText();
                return Optional.of(switch (state) {
                    case "CANCELLED" -> "Task `" + cancel.group(1) + "` cancelled.";
                    case "RUNNING" -> "Stopping task `" + cancel.group(1) + "`…";
                    default -> "Task `" + cancel.group(1) + "` had already ended (" + state.toLowerCase() + ").";
                });
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of("Interrupted.");
        } catch (Exception e) {
            log.warn("Claude Code tasks could not be reached at {}: {}", base, e.toString());
            return Optional.of("Claude Code could not be reached: " + e.getMessage());
        }
        return Optional.empty();
    }

    record Reply(JsonNode body, String problem) {
    }

    private Reply send(String method, String url, String authorization, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json");
        if (authorization != null && !authorization.isBlank()) {
            builder.header("Authorization", authorization);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode node;
        try {
            node = json.readTree(response.body());
        } catch (Exception e) {
            node = json.nullNode();
        }
        if (response.statusCode() / 100 != 2) {
            var error = node == null ? null : node.path("error");
            return new Reply(null, error != null && error.isTextual() ? error.asText()
                    : "Claude Code answered HTTP " + response.statusCode() + ".");
        }
        return new Reply(node, null);
    }

    static String list(JsonNode tasks) {
        if (tasks == null || !tasks.isArray() || tasks.isEmpty()) {
            return "No tasks yet. `/task <what to do>` starts one.";
        }
        var out = new StringBuilder("| Task | State | Time | What |\n|---|---|---|---|\n");
        int n = 0;
        for (var t : tasks) {
            if (n++ == LISTED) {
                break;
            }
            var what = t.path("title").asText();
            if ("RUNNING".equals(t.path("state").asText()) && t.hasNonNull("progress")) {
                what += " — _" + t.path("progress").asText() + "_";
            }
            out.append("| `").append(t.path("id").asText()).append("` | ").append(state(t)).append(" | ")
                    .append(duration(t.path("seconds").asLong())).append(" | ")
                    .append(what.replace("|", "\\|")).append(" |\n");
        }
        if (tasks.size() > LISTED) {
            out.append("\n…and ").append(tasks.size() - LISTED).append(" older.");
        }
        return out.append("\n`/tasks <id>` shows one with its result.").toString();
    }

    static String detail(JsonNode t) {
        var out = new StringBuilder("**Task `").append(t.path("id").asText()).append("`** — ")
                .append(t.path("title").asText()).append("\n\n")
                .append(state(t)).append(" · ").append(duration(t.path("seconds").asLong()))
                .append(" · ").append(t.path("toolsUsed").asInt()).append(" tool uses");
        if ("RUNNING".equals(t.path("state").asText())) {
            if (t.hasNonNull("progress")) {
                out.append("\n\nNow: _").append(t.path("progress").asText()).append("_");
            }
            var last = t.path("lastTools");
            if (last.isArray() && !last.isEmpty()) {
                out.append("\n\nLately:\n");
                last.forEach(tool -> out.append("- ").append(tool.asText()).append('\n'));
            }
        }
        if (t.hasNonNull("result") && !t.path("result").asText().isBlank()) {
            out.append("\n\n").append(t.path("result").asText());
        }
        return out.toString();
    }

    private static String state(JsonNode t) {
        return switch (t.path("state").asText()) {
            case "QUEUED" -> "⏳ queued";
            case "RUNNING" -> "▶ running";
            case "DONE" -> "✅ done";
            case "FAILED" -> "❌ failed";
            case "CANCELLED" -> "⏹ cancelled";
            case "INTERRUPTED" -> "⚠ interrupted";
            default -> t.path("state").asText().toLowerCase();
        };
    }

    private static String duration(long seconds) {
        if (seconds < 60) {
            return seconds + " s";
        }
        if (seconds < 3600) {
            return seconds / 60 + " min";
        }
        return seconds / 3600 + " h " + (seconds % 3600) / 60 + " min";
    }
}
