package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.run.TurnEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * A background task: something asked of an account's Claude Code that runs whether or not anyone
 * is watching, one after another per account, and is kept (on the account's volume) after it ends.
 *
 * @param conversation the Claude Code session it runs in: its own unless the caller named one
 * @param title        the first line of the message, short, for lists and notifications
 * @param progress     what it is doing now (the last tool), or why it waits
 * @param result       Claude Code's answer, or why it did not finish
 * @param origin       who asked and for which agent: what its usage is recorded against
 */
public record Task(String id, String account, String conversation, String title, String message,
                   String systemPrompt, State state, Instant created, Instant started, Instant ended,
                   String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                   Origin origin) {

    public enum State {
        QUEUED, RUNNING, DONE, FAILED, CANCELLED, INTERRUPTED;

        public boolean finished() {
            return this != QUEUED && this != RUNNING;
        }
    }

    /** Who asked, as their token said, and the agent it was asked through (null when asked directly). */
    public record Origin(String subject, String username, List<String> roles, String tenant,
                         String agentId, String llmId, String model) {

        public Origin {
            roles = roles == null ? List.of() : List.copyOf(roles);
        }

        public String who() {
            return username != null ? username : subject;
        }
    }

    public Task {
        tools = tools == null ? List.of() : List.copyOf(tools);
        usage = usage == null ? TurnEvent.Usage.none() : usage;
    }

    static String titleOf(String message) {
        var first = message == null ? "" : message.strip().lines().findFirst().orElse("");
        return first.length() > 80 ? first.substring(0, 79) + "…" : first;
    }

    public Duration took() {
        if (started == null) {
            return Duration.ZERO;
        }
        return Duration.between(started, ended != null ? ended : Instant.now());
    }

    Task running(Instant at) {
        return new Task(id, account, conversation, title, message, systemPrompt, State.RUNNING, created, at, null,
                "Starting…", tools, result, usage, costUsd, origin);
    }

    Task progressing(String now, List<String> toolsSoFar) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                now, toolsSoFar, result, usage, costUsd, origin);
    }

    Task ended(State end, String text, TurnEvent.Usage used, Double cost, Instant at) {
        return new Task(id, account, conversation, title, message, systemPrompt, end, created,
                started, at, null, tools, text, used, cost, origin);
    }
}
