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
