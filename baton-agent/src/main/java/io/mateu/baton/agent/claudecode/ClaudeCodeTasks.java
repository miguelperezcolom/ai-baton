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
 *   <li>{@code /task [--model <model>] [--effort <level>] <what to do>}: queues it; it runs whether
 *       or not anyone is still connected, in a work tree of its own on branch {@code baton/task-<id>}.
 *       {@code --model} is an alias (opus, sonnet, haiku, fable) or a full model id, {@code --effort}
 *       one of low, medium, high, xhigh, max; without them, the account's;</li>
 *   <li>{@code /tasks}: the latest tasks, how far along each is and what it is doing;</li>
 *   <li>{@code /tasks <id>}: one task, with its result or its question;</li>
 *   <li>{@code /pause <id>}: stops one at its next safe point, keeping its conversation;</li>
 *   <li>{@code /resume <id> [instruction]}: carries a paused one on (told the instruction, or to
 *       carry on where it left off);</li>
 *   <li>{@code /answer <id> <answer>}: answers the question one ended with, and it carries on;</li>
 *   <li>{@code /cancel <id>}: cancels one waiting or paused, or stops one running;</li>
 *   <li>{@code /remove <id>}: removes one that has ended, and its work tree (its branch is kept
 *       while it holds work found on no other branch).</li>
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
    private static final Pattern REMOVE = Pattern.compile("^/remove\\s+([A-Za-z0-9-]+)\\s*$");
    private static final Pattern BARE = Pattern.compile("^/(pause|resume|answer|cancel|remove)\\s*$");
    /** {@code --model sonnet} or {@code --effort=high}, before the task's text. */
    private static final Pattern OPTION = Pattern.compile("(?s)^--(model|effort)(?:\\s+|=)(\\S+)\\s*(.*)$");
    private static final Pattern PAUSE = Pattern.compile("^/pause\\s+([A-Za-z0-9-]+)\\s*$");
    private static final Pattern RESUME = Pattern.compile("(?s)^/resume\\s+([A-Za-z0-9-]+)(?:\\s+(.+))?$");
    private static final Pattern ANSWER = Pattern.compile("(?s)^/answer\\s+([A-Za-z0-9-]+)(?:\\s+(.+))?$");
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
                || REMOVE.matcher(m).matches()
                || PAUSE.matcher(m).matches() || RESUME.matcher(m).matches() || ANSWER.matcher(m).matches()
                || m.equals("/task") || BARE.matcher(m).matches() || LOGIN.matcher(m).matches() || REMOTE.matcher(m).matches()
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
                var asked = TaskOptions.parse(task.group(1));
                if (asked.text().isBlank()) {
                    return Optional.of("Say what to do after the options: `/task --model sonnet --effort high "
                            + "run the tests and fix what fails`.");
                }
                var body = new LinkedHashMap<String, Object>();
                body.put("message", asked.text());
                if (asked.model() != null) {
                    body.put("model", asked.model());
                }
                if (asked.effort() != null) {
                    body.put("effort", asked.effort());
                }
                body.put("systemPrompt", config.systemPrompt());
                body.put("agentId", config.agentId());
                if (config.llm() != null) {
                    body.put("llmId", config.llm().id());
                    // What usage is counted against; "model" is Claude Code's for this task.
                    body.put("llmModel", config.llm().model() == null ? "claude-code" : config.llm().model());
                }
                var node = send("POST", base, authorization, json.writeValueAsString(body));
                if (node.problem() != null) {
                    return Optional.of(node.problem());
                }
                var t = node.body();
                int ahead = t.path("ahead").asInt(0);
                return Optional.of("Queued task `" + t.path("id").asText() + "`: " + t.path("title").asText() + "\n\n"
                        + runsWith(t)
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
            if (BARE.matcher(m).matches()) {
                return Optional.of("Say which task: `" + m + " <id>`" + (m.equals("/answer") ? " followed by the answer"
                        : m.equals("/resume") ? ", and optionally what to do next" : "") + ". `/tasks` lists them.");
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
            var control = control(base, authorization, m);
            if (control != null) {
                return Optional.of(control);
            }
            var remove = REMOVE.matcher(m);
            if (remove.matches()) {
                var node = send("DELETE", base + "/" + remove.group(1), authorization, null);
                if (node.problem() != null) {
                    return Optional.of(node.problem());
                }
                var out = new StringBuilder("Task `" + remove.group(1) + "` removed, and its work tree.");
                var kept = node.body().path("kept");
                if (kept.isArray() && !kept.isEmpty()) {
                    out.append(" Kept, because it holds work found nowhere else:\n");
                    kept.forEach(k -> out.append("- ").append(k.asText()).append('\n'));
                }
                return Optional.of(out.toString());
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
                    case "PAUSED" -> "Task `" + cancel.group(1) + "` is paused; it is cancelled now.";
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

    /** {@code /pause}, {@code /resume} and {@code /answer}; null when it is none of them. */
    private String control(String base, String authorization, String m) throws Exception {
        var pause = PAUSE.matcher(m);
        if (pause.matches()) {
            var id = pause.group(1);
            var r = send("POST", base + "/" + id + "/pause", authorization, "{}");
            if (r.problem() != null) {
                return r.problem();
            }
            return "PAUSED".equals(r.body().path("state").asText())
                    ? "Task `" + id + "` paused before it started. `/resume " + id + "` puts it back in the queue."
                    : "Pausing task `" + id + "` at its next safe point (when no tool is at work); its conversation "
                    + "is kept. `/resume " + id + "` carries it on.";
        }
        var resume = RESUME.matcher(m);
        if (resume.matches()) {
            var id = resume.group(1);
            var body = new LinkedHashMap<String, Object>();
            if (resume.group(2) != null && !resume.group(2).isBlank()) {
                body.put("message", resume.group(2).strip());
            }
            var r = send("POST", base + "/" + id + "/resume", authorization, json.writeValueAsString(body));
            return r.problem() != null ? r.problem() : "Task `" + id + "` resumed: " + queued(r.body())
                    + ", in the same conversation" + (body.isEmpty() ? ", where it left off." : ", with your instruction.");
        }
        var answer = ANSWER.matcher(m);
        if (answer.matches()) {
            var id = answer.group(1);
            if (answer.group(2) == null || answer.group(2).isBlank()) {
                return "Say the answer: `/answer " + id + " yes, go ahead`.";
            }
            var r = send("POST", base + "/" + id + "/answer", authorization,
                    json.writeValueAsString(java.util.Map.of("message", answer.group(2).strip())));
            return r.problem() != null ? r.problem() : "Answer sent. Task `" + id + "` carries on: " + queued(r.body()) + ".";
        }
        return null;
    }

    /** The options before a task's text, and the text. */
    record TaskOptions(String model, String effort, String text) {

        static TaskOptions parse(String request) {
            String model = null;
            String effort = null;
            var rest = request.strip();
            var option = OPTION.matcher(rest);
            while (option.matches()) {
                if (option.group(1).equals("model")) {
                    model = option.group(2);
                } else {
                    effort = option.group(2);
                }
                rest = option.group(3).strip();
                option = OPTION.matcher(rest);
            }
            return new TaskOptions(model, effort, rest);
        }
    }

    /** "Runs with model sonnet, effort high, on branch `baton/task-x`. "; "" when it says none of them. */
    static String runsWith(JsonNode t) {
        var parts = new java.util.ArrayList<String>();
        if (t.hasNonNull("model")) {
            parts.add("model " + t.path("model").asText());
        }
        if (t.hasNonNull("effort")) {
            parts.add("effort " + t.path("effort").asText());
        }
        if (t.hasNonNull("branch")) {
            parts.add("on branch `" + t.path("branch").asText() + "`");
        }
        return parts.isEmpty() ? "" : "Runs with " + String.join(", ", parts) + ". ";
    }

    private static String queued(JsonNode t) {
        int ahead = t.path("ahead").asInt(0);
        return ahead == 0 ? "it starts now" : ahead + (ahead == 1 ? " task is" : " tasks are") + " ahead of it";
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
            if ("RUNNING".equals(t.path("state").asText())) {
                var now = t.hasNonNull("step") ? t.path("step").asText() : t.path("progress").asText(null);
                if (now != null && !now.isBlank()) {
                    what += " — _" + now + "_";
                }
            }
            out.append("| `").append(t.path("id").asText()).append("` | ").append(state(t)).append(" | ")
                    .append(duration(t.path("seconds").asLong())).append(" | ")
                    .append(what.replace("|", "\\|")).append(" |\n");
        }
        if (tasks.size() > LISTED) {
            out.append("\n…and ").append(tasks.size() - LISTED).append(" older.");
        }
        return out.append("\n`/tasks <id>` shows one with its result; `/pause`, `/resume`, `/answer`, `/cancel` and "
                + "`/remove <id>` act on it.").toString();
    }

    static String detail(JsonNode t) {
        var out = new StringBuilder("**Task `").append(t.path("id").asText()).append("`** — ")
                .append(t.path("title").asText()).append("\n\n")
                .append(state(t)).append(" · ").append(duration(t.path("seconds").asLong()))
                .append(" · ").append(t.path("toolsUsed").asInt()).append(" tool uses")
                .append(t.hasNonNull("model") ? " · model " + t.path("model").asText() : "")
                .append(t.hasNonNull("effort") ? " · effort " + t.path("effort").asText() : "")
                .append(t.hasNonNull("branch") ? " · branch `" + t.path("branch").asText() + "`" : "");
        if (t.hasNonNull("total")) {
            out.append("\n\nProgress: ").append(bar(t)).append(t.hasNonNull("step") ? " — " + t.path("step").asText() : "");
            out.append(checklist(t));
        }
        if ("RUNNING".equals(t.path("state").asText()) || "PAUSED".equals(t.path("state").asText())) {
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
        var id = t.path("id").asText();
        if (t.path("needsInput").asBoolean(false)) {
            out.append("\n\n❓ It needs you: `/answer ").append(id).append(" <your answer>` and it carries on.");
        } else if ("PAUSED".equals(t.path("state").asText()) || "INTERRUPTED".equals(t.path("state").asText())) {
            out.append("\n\n`/resume ").append(id).append(" [instruction]` carries it on.");
        }
        return out.toString();
    }

    /** The plan's steps, when the task named them: ✅ done, ▶ the current one, ◻ still to do. */
    static String checklist(JsonNode t) {
        var steps = t.path("steps");
        if (!steps.isArray() || steps.isEmpty()) {
            return "";
        }
        int done = t.path("done").asInt(0);
        var going = "RUNNING".equals(t.path("state").asText()) || "PAUSED".equals(t.path("state").asText());
        var out = new StringBuilder("\n");
        for (int i = 0; i < steps.size(); i++) {
            var mark = i < done ? "✅" : i == done && going ? "▶" : "◻";
            out.append('\n').append(mark).append(' ').append(steps.get(i).asText());
        }
        return out.toString();
    }

    /** "▰▰▰▱▱▱▱▱ 3/8", or "…" while running without a plan. */
    static String bar(JsonNode t) {
        if (!t.hasNonNull("total") || t.path("total").asInt() < 1) {
            return "RUNNING".equals(t.path("state").asText()) ? "…" : "";
        }
        int total = t.path("total").asInt();
        int done = Math.max(0, Math.min(total, t.path("done").asInt(0)));
        int filled = (int) Math.round(8.0 * done / total);
        return "▰".repeat(filled) + "▱".repeat(8 - filled) + " " + done + "/" + total;
    }

    private static String state(JsonNode t) {
        if (t.path("needsInput").asBoolean(false)) {
            return "❓ needs you";
        }
        return switch (t.path("state").asText()) {
            case "QUEUED" -> "⏳ queued";
            case "RUNNING" -> "▶ running " + bar(t);
            case "PAUSED" -> "⏸ paused" + (t.hasNonNull("total") ? " " + bar(t) : "");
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
