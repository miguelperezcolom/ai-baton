package io.mateu.baton.claudecode.run;

/**
 * What a turn reports while it runs, as read from Claude Code's {@code stream-json} output. The
 * same events go to a streaming caller (as server-sent events named by {@link #type()}) and make
 * up the answer of a caller that waits.
 */
public sealed interface TurnEvent {

    String type();

    /** Claude Code started (or resumed) its session. */
    record Started(String sessionId, String model) implements TurnEvent {
        public String type() { return "started"; }
    }

    /** A piece of the answer, as Claude Code wrote it. */
    record Text(String text) implements TurnEvent {
        public String type() { return "text"; }
    }

    /** Claude Code used a tool: {@code summary} is what a person watching wants to read. */
    record Tool(String name, String summary) implements TurnEvent {
        public String type() { return "tool"; }
    }

    /**
     * What a tool gave back, cut short: kept in a background task's transcript, never streamed to a
     * caller (it can be long, and the answer does not need it).
     */
    record ToolResult(String content, boolean error) implements TurnEvent {
        public String type() { return "tool_result"; }
    }

    /**
     * A tool call that says how the work goes rather than doing any of it: Claude Code's own plan
     * ({@code TodoWrite}, {@code TaskCreate}, {@code TaskUpdate}) or Baton's task tools
     * ({@code report_progress}, {@code needs_input}). Read by the background tasks; never streamed
     * to a caller, which already gets the matching {@link Tool} event.
     *
     * @param tool  the tool's name as Claude Code calls it
     * @param input its input, as Claude Code sent it
     */
    record Signal(String tool, tools.jackson.databind.JsonNode input) implements TurnEvent {
        public String type() { return "signal"; }
    }

    /** The turn finished. {@code text} is Claude Code's final answer. */
    record Result(String text, boolean error, String sessionId, Usage usage, Double costUsd,
                  long durationMs, int numTurns) implements TurnEvent {
        public String type() { return "result"; }
    }

    /** The turn could not run or did not finish: refused, timed out, cancelled, or the CLI failed. */
    record Failure(String message) implements TurnEvent {
        public String type() { return "error"; }
    }

    /** Tokens as Claude Code reports them for the whole turn. */
    record Usage(long inputTokens, long outputTokens, long cacheReadInputTokens,
                 long cacheCreationInputTokens) {
        public static Usage none() {
            return new Usage(0, 0, 0, 0);
        }
    }
}
