package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.run.TaskTools;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The MCP server of a background task's own run (see {@link TaskTools}): streamable HTTP, no
 * session, JSON answers. {@code POST /task-tools/{key}/mcp}, where the key is the run's own and
 * dies with it.
 *
 * <p>It only acknowledges: the progress and the question are read from Claude Code's stream-json
 * output, where the same call shows up as a {@code tool_use}.
 */
@RestController
public class TaskToolsController {

    private static final String PROTOCOL = "2025-06-18";

    private final TaskTools tools;

    public TaskToolsController(TaskTools tools) {
        this.tools = tools;
    }

    @PostMapping(path = "/task-tools/{key}/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> mcp(@PathVariable("key") String key, @RequestBody JsonNode request) {
        if (!tools.isOpen(key)) {
            return ResponseEntity.notFound().build();
        }
        if (!request.has("id") || request.get("id").isNull()) {
            // A notification (initialized, cancelled…): nothing to answer.
            return ResponseEntity.accepted().build();
        }
        var method = request.path("method").asString("");
        Object result = switch (method) {
            case "initialize" -> Map.of(
                    "protocolVersion", request.path("params").path("protocolVersion").asString(PROTOCOL),
                    "capabilities", Map.of("tools", Map.of()),
                    "serverInfo", Map.of("name", "baton-task", "version", "1"));
            case "ping" -> Map.of();
            case "tools/list" -> Map.of("tools", List.of(reportProgress(), needsInput()));
            case "tools/call" -> call(request.path("params"));
            default -> null;
        };
        var answer = new LinkedHashMap<String, Object>();
        answer.put("jsonrpc", "2.0");
        answer.put("id", request.get("id"));
        if (result == null) {
            answer.put("error", Map.of("code", -32601, "message", "Method not found: " + method));
        } else {
            answer.put("result", result);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(answer);
    }

    private static Map<String, Object> call(JsonNode params) {
        var name = params.path("name").asString("");
        var args = params.path("arguments");
        String text;
        boolean error = false;
        switch (name) {
            case "report_progress" -> {
                int done = args.path("done").asInt(-1);
                int total = args.path("total").asInt(-1);
                if (done < 0 || total < 1 || done > total) {
                    text = "Not recorded: done must be between 0 and total, and total at least 1.";
                    error = true;
                } else {
                    text = "Progress noted: " + done + "/" + total + ".";
                }
            }
            case "needs_input" -> {
                error = args.path("question").asString("").isBlank();
                text = error ? "Not recorded: say the question."
                        : "Question noted. End your turn now; the user's answer will come as the next message.";
            }
            default -> {
                text = "No such tool: " + name;
                error = true;
            }
        }
        return Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", error);
    }

    private static Map<String, Object> reportProgress() {
        return Map.of(
                "name", "report_progress",
                "description", "Tells the user how far along this background task is. Call it before any "
                        + "work with your plan (done=0, total, steps), again each time a step finishes, and "
                        + "with the new steps if the plan changes.",
                "inputSchema", Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "done", Map.of("type", "integer", "minimum", 0,
                                        "description", "Steps finished so far."),
                                "total", Map.of("type", "integer", "minimum", 1,
                                        "description", "Steps in the plan."),
                                "step", Map.of("type", "string",
                                        "description", "What you are doing now, in a few words."),
                                "steps", Map.of("type", "array", "items", Map.of("type", "string"),
                                        "description", "The plan: a short name for each step, in order "
                                                + "(as many as total). Optional after the first call while "
                                                + "the plan does not change.")),
                        "required", List.of("done", "total", "step")));
    }

    private static Map<String, Object> needsInput() {
        return Map.of(
                "name", "needs_input",
                "description", "Asks the user a question this task cannot go on without. End your turn "
                        + "after calling it: the answer comes as the next message.",
                "inputSchema", Map.of(
                        "type", "object",
                        "properties", Map.of("question", Map.of("type", "string",
                                "description", "The question, complete enough to answer on its own.")),
                        "required", List.of("question")));
    }
}
