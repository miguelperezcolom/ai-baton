package io.mateu.baton.claudecode.run;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The tools a background task's Claude Code gets to say how its work goes: {@code report_progress}
 * ({@code done}, {@code total}, {@code step} and, optionally, {@code steps}: the plan's step names)
 * and {@code needs_input} ({@code question}). The system prompt makes the plan mandatory.
 *
 * <p><b>Why tools of our own.</b> Claude Code's own task list ({@code TodoWrite}, or
 * {@code TaskCreate}/{@code TaskUpdate}) would cost nothing, and it is read when it is there; but
 * {@code claude -p} (2.1.337, the version the image installs) offers neither, and has no
 * {@code AskUserQuestion} either. So a task's run gets a tiny MCP server, served by this same
 * service ({@link io.mateu.baton.claudecode.web.TaskToolsController}), and one paragraph of
 * system prompt saying when to call it.
 *
 * <p><b>Where the progress is read.</b> Not from the MCP call: from the {@code tool_use} event
 * Claude Code writes to its stream-json output, which the run already reads. The server only
 * answers "noted", so the stream stays the single source and a run is tested with a stub CLI.
 *
 * <p><b>Who may call it.</b> Each run gets its own random key, part of the server's URL and alive
 * only while the run is: there is no bearer token to give a CLI, and the key opens nothing but
 * an acknowledgement.
 */
@Component
public class TaskTools {

    /** The MCP server's name in Claude Code: its tools are {@code mcp__baton__*}. */
    public static final String SERVER = "baton";
    public static final String REPORT_PROGRESS = "mcp__baton__report_progress";
    public static final String NEEDS_INPUT = "mcp__baton__needs_input";

    /** Tool calls that are read as signals: Baton's, and Claude Code's own plan tools. */
    private static final Set<String> SIGNALS = Set.of(REPORT_PROGRESS, NEEDS_INPUT, "TodoWrite", "TaskCreate",
            "TaskUpdate");

    /** What a task's Claude Code is told, appended to the system prompt. */
    public static final String SYSTEM_PROMPT = """
            You are running as a background task: nobody watches live, and the user follows it on \
            a progress bar and a checklist. Before doing any work, always make a short plan of 1 to \
            10 steps, even for a small task, and right away call report_progress with done=0, the \
            total, steps (the short name of each step, in order) and step (the first one). Call it \
            again each time a step finishes (done = steps finished, step = what you are doing now). \
            If the plan changes, call it with the new total and steps. \
            If you cannot go on without a decision only the user can make, call needs_input with \
            the question, then end your turn: the user's answer will come as the next message. \
            Do not ask when a sensible default exists; say what you chose instead.""";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String url;
    private final Set<String> open = ConcurrentHashMap.newKeySet();

    public TaskTools(@Value("${baton.claude-code.task-tools.url:http://127.0.0.1:${server.port:8120}}") String url) {
        this.url = url.replaceAll("/+$", "");
    }

    public static boolean isSignal(String tool) {
        return SIGNALS.contains(tool);
    }

    /** A key for one run; {@link #close} it when the run ends. */
    public String open() {
        var bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        var key = HexFormat.of().formatHex(bytes);
        open.add(key);
        return key;
    }

    public void close(String key) {
        if (key != null) {
            open.remove(key);
        }
    }

    public boolean isOpen(String key) {
        return key != null && open.contains(key);
    }

    /** The {@code --mcp-config} of a run: this service's MCP server under that run's key. */
    public String mcpConfig(String key) {
        return JSON.writeValueAsString(Map.of("mcpServers", Map.of(SERVER,
                Map.of("type", "http", "url", url + "/task-tools/" + key + "/mcp"))));
    }

    /** The tools a run may call without asking: no one is there to say yes. */
    public static List<String> allowed() {
        return List.of(REPORT_PROGRESS, NEEDS_INPUT);
    }
}
