package io.mateu.baton.claudecode.run;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads one line of {@code claude -p --output-format stream-json --verbose}: a JSON object whose
 * {@code type} is {@code system} (the session's {@code init}), {@code assistant} (a message with
 * text and tool calls), {@code user} (tool results, read for a task's transcript and never streamed) or
 * {@code result}
 * (the end of the turn).
 *
 * <p>Lenient on purpose: a line that is not JSON, or a type this does not know, is no event, so a
 * newer CLI that says more does not break a turn.
 */
public final class StreamJsonEvents {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int SUMMARY_MAX = 160;
    static final int TOOL_RESULT_MAX = 2000;

    private StreamJsonEvents() {
    }

    public static List<TurnEvent> parse(String line) {
        if (line == null || line.isBlank() || line.charAt(0) != '{') {
            return List.of();
        }
        JsonNode node;
        try {
            node = JSON.readTree(line);
        } catch (Exception e) {
            return List.of();
        }
        return switch (text(node, "type")) {
            case "system" -> "init".equals(text(node, "subtype"))
                    ? List.of(new TurnEvent.Started(text(node, "session_id"), text(node, "model")))
                    : List.of();
            case "assistant" -> assistant(node.path("message").path("content"));
            case "user" -> toolResults(node.path("message").path("content"));
            case "result" -> List.of(result(node));
            default -> List.of();
        };
    }

    private static List<TurnEvent> assistant(JsonNode content) {
        var events = new ArrayList<TurnEvent>();
        for (int i = 0; i < content.size(); i++) {
            var part = content.get(i);
            switch (text(part, "type")) {
                case "text" -> {
                    var text = text(part, "text");
                    if (!text.isEmpty()) {
                        events.add(new TurnEvent.Text(text));
                    }
                }
                case "tool_use" -> {
                    var name = text(part, "name");
                    events.add(new TurnEvent.Tool(name, summary(name, part.path("input"))));
                    if (TaskTools.isSignal(name)) {
                        events.add(new TurnEvent.Signal(name, part.path("input")));
                    }
                }
                default -> {
                }
            }
        }
        return events;
    }

    /** What the tools gave back, cut to {@link #TOOL_RESULT_MAX} characters each. */
    private static List<TurnEvent> toolResults(JsonNode content) {
        var events = new ArrayList<TurnEvent>();
        for (var part : content) {
            if (!"tool_result".equals(text(part, "type"))) {
                continue;
            }
            var said = new StringBuilder();
            var value = part.path("content");
            if (value.isString()) {
                said.append(value.asString());
            } else {
                for (var piece : value) {
                    if ("text".equals(text(piece, "type"))) {
                        said.append(said.isEmpty() ? "" : "\n").append(text(piece, "text"));
                    } else if (!text(piece, "type").isEmpty()) {
                        said.append(said.isEmpty() ? "" : "\n").append("[").append(text(piece, "type")).append("]");
                    }
                }
            }
            var all = said.toString();
            var cut = all.length() > TOOL_RESULT_MAX ? all.substring(0, TOOL_RESULT_MAX) + "… (" + (all.length()
                    - TOOL_RESULT_MAX) + " more characters)" : all;
            events.add(new TurnEvent.ToolResult(cut, part.path("is_error").asBoolean(false)));
        }
        return events;
    }

    private static TurnEvent.Result result(JsonNode node) {
        var usage = node.path("usage");
        var error = node.path("is_error").asBoolean(false) || !"success".equals(text(node, "subtype"));
        var text = text(node, "result");
        if (error && text.isEmpty()) {
            text = "Claude Code stopped: " + text(node, "subtype");
        }
        return new TurnEvent.Result(text, error, text(node, "session_id"),
                new TurnEvent.Usage(usage.path("input_tokens").asLong(0), usage.path("output_tokens").asLong(0),
                        usage.path("cache_read_input_tokens").asLong(0),
                        usage.path("cache_creation_input_tokens").asLong(0)),
                node.hasNonNull("total_cost_usd") ? node.get("total_cost_usd").asDouble() : null,
                node.path("duration_ms").asLong(0), node.path("num_turns").asInt(0));
    }

    /**
     * How many tool results a line carries: a {@code user} message answering tool calls. Between
     * a tool call and its result the tool is still at work, so this is how a pause finds a point
     * where nothing is half done.
     */
    public static int toolResults(String line) {
        if (line == null || !line.contains("\"tool_result\"")) {
            return 0;
        }
        try {
            var node = JSON.readTree(line);
            if (!"user".equals(text(node, "type"))) {
                return 0;
            }
            int n = 0;
            for (var part : node.path("message").path("content")) {
                if ("tool_result".equals(text(part, "type"))) {
                    n++;
                }
            }
            return n;
        } catch (Exception e) {
            return 0;
        }
    }

    /** "Editing src/Foo.java", "Running mvn test": what the tool is doing, in a line. */
    static String summary(String tool, JsonNode input) {
        var s = switch (tool) {
            case "Read" -> "Reading " + text(input, "file_path");
            case "Edit", "MultiEdit" -> "Editing " + text(input, "file_path");
            case "Write" -> "Writing " + text(input, "file_path");
            case "Bash" -> "Running " + text(input, "command");
            case "Grep" -> "Searching for " + text(input, "pattern");
            case "Glob" -> "Listing " + text(input, "pattern");
            case "WebFetch" -> "Fetching " + text(input, "url");
            case "WebSearch" -> "Searching the web for " + text(input, "query");
            case "TodoWrite", "TaskCreate", "TaskUpdate" -> "Updating its plan";
            case TaskTools.REPORT_PROGRESS -> "Progress " + text(input, "done") + "/" + text(input, "total")
                    + ": " + text(input, "step");
            case TaskTools.NEEDS_INPUT -> "Asking: " + text(input, "question");
            case "Task" -> "Delegating: " + text(input, "description");
            default -> "Using " + tool;
        };
        s = s.strip().replaceAll("\\s+", " ");
        return s.length() > SUMMARY_MAX ? s.substring(0, SUMMARY_MAX - 1) + "…" : s;
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? "" : value.asString();
    }
}
