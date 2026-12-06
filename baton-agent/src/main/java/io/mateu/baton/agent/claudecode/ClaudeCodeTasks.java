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
 *
 * <p>And for Remote Control (the account's Claude Code, opened from claude.ai/code or the Claude
 * app) and the account's plugins and skills; these are the owner's alone:
 *
 * <ul>
 *   <li>{@code /login}: the address to sign in to claude.ai with; {@code /login <code>} finishes it;</li>
 *   <li>{@code /logout}: signs out and stops Remote Control;</li>
 *   <li>{@code /remote}: whether it runs, and the session's address; {@code /remote on|off}.</li>
 *   <li>{@code /extensions}: installs the account's plugins and skills now.</li>
 * </ul>
 *
 * <p>The sign-in code never reaches the conversation's history nor a trace: see {@link #redact}.
 */
@Component
public class ClaudeCodeTasks {

    private static final Logger log = LoggerFactory.getLogger(ClaudeCodeTasks.class);
    private static final Pattern TASK = Pattern.compile("(?s)^/task\\s+(.+)$");
    private static final Pattern TASKS = Pattern.compile("^/tasks(?:\\s+([A-Za-z0-9-]+))?\\s*$");
    private static final Pattern CANCEL = Pattern.compile("^/cancel\\s+([A-Za-z0-9-]+)\\s*$");
    private static final Pattern LOGIN = Pattern.compile("^/login(?:\\s+(\\S+))?\\s*$");
    private static final Pattern REMOTE = Pattern.compile("^/remote(?:\\s+(on|off|start|stop))?\\s*$");
    private static final Pattern OTHER = Pattern.compile("^/(logout|extensions)\\s*$");
    private static final int LISTED = 10;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();

    /** Whether the message is one of the commands, before anything is sent. */
    public static boolean isCommand(String message) {
        var m = message == null ? "" : message.strip();
        return TASK.matcher(m).matches() || TASKS.matcher(m).matches() || CANCEL.matcher(m).matches()
                || m.equals("/task") || LOGIN.matcher(m).matches() || REMOTE.matcher(m).matches()
                || OTHER.matcher(m).matches();
    }

    /** The message as it may be kept or recorded: a sign-in code is replaced. */
    public static String redact(String message) {
        if (message == null) {
            return null;
        }
        var m = LOGIN.matcher(message.strip());
        return m.matches() && m.group(1) != null ? "/login [code]" : message;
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
            var remote = remote(config, authorization, m);
            if (remote != null) {
                return Optional.of(remote);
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

    /** The Remote Control, sign-in and extension commands; null when it is none of them. */
    private String remote(AgentConfig config, String authorization, String m) throws Exception {
        var account = config.claudeCode().url();
        var login = LOGIN.matcher(m);
        if (login.matches()) {
            if (login.group(1) == null) {
                var r = send("POST", account + "/login", authorization, "{}");
                if (r.problem() != null) {
                    return r.problem();
                }
                return "Open this address and sign in with the Claude account this agent should use "
                        + "(Pro, Max, Team or Enterprise):\n\n" + r.body().path("url").asText()
                        + "\n\nThen send `/login <code>` with the code it shows. The address is valid for 10 minutes.";
            }
            var r = send("POST", account + "/login", authorization,
                    json.writeValueAsString(java.util.Map.of("code", login.group(1))));
            return r.problem() != null ? r.problem()
                    : "Signed in to claude.ai. `/remote on` opens Remote Control.";
        }
        if (m.equals("/logout")) {
            var r = send("POST", account + "/logout", authorization, "{}");
            return r.problem() != null ? r.problem() : "Signed out of claude.ai; Remote Control is off.";
        }
        if (m.equals("/extensions")) {
            var r = send("POST", account + "/extensions", authorization, "{}");
            if (r.problem() != null) {
                return r.problem();
            }
            var problems = r.body().path("problems");
            if (!problems.isArray() || problems.isEmpty()) {
                return "Plugins and skills are installed as the account lists them.";
            }
            var out = new StringBuilder("Some plugin or skill steps failed (they are tried again before the next turn):\n");
            problems.forEach(p -> out.append("- ").append(p.asText()).append('\n'));
            return out.toString();
        }
        var remote = REMOTE.matcher(m);
        if (!remote.matches()) {
            return null;
        }
        Reply r;
        if (remote.group(1) == null) {
            r = send("GET", account + "/remote", authorization, null);
        } else if (remote.group(1).equals("on") || remote.group(1).equals("start")) {
            r = send("POST", account + "/remote/start", authorization, "{}");
        } else {
            r = send("POST", account + "/remote/stop", authorization, "{}");
        }
        return r.problem() != null ? r.problem() : remoteStatus(r.body());
    }

    static String remoteStatus(JsonNode s) {
        if (!s.path("allowed").asBoolean()) {
            return "Remote Control is off for this account: turn it on in the console "
                    + "(Claude Code accounts → Remote Control, plugins and skills).";
        }
        if (!s.path("signedIn").asBoolean()) {
            return "Remote Control needs a claude.ai sign-in: send `/login`.";
        }
        var state = s.path("state").asText();
        return switch (state) {
            case "RUNNING" -> "▶ Remote Control is running: open " + s.path("url").asText()
                    + " or find it in the Claude app (Code tab). `/remote off` stops it.";
            case "STARTING" -> "Remote Control is starting… `/remote` again in a few seconds shows its address.";
            case "RESTARTING" -> "Remote Control stopped and is starting again.";
            case "FAILED" -> "❌ Remote Control keeps stopping, so it was left off. Its last lines:\n\n```\n"
                    + tailLines(s.path("lastOutput").asText(), 15) + "\n```\n\n`/remote on` tries again.";
            default -> "Remote Control is off. `/remote on` starts it.";
        };
    }

    private static String tailLines(String text, int n) {
        var lines = text.lines().toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - n), lines.size()));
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
