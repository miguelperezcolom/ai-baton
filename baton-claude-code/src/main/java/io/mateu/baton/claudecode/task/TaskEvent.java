package io.mateu.baton.claudecode.task;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Something that happened to a background task, as it is published ({@link TaskEvents}): to the
 * Activity's live stream, the account's webhook when it asks for that type, and Kafka when it is on.
 * Never a token, a prompt or a system prompt in it.
 *
 * @param eventId  unique, to deduplicate
 * @param seq      increasing over all events of this service since it started: the order they
 *                 happened in, so also each task's order
 * @param state    the task's state after it
 * @param progress what it is doing now, or why it waits
 * @param done     steps finished ({@code PROGRESS} and later); null without a plan
 * @param total    steps in its plan; null without a plan
 * @param step     the step it is on
 * @param steps    the plan's step names, when it named them
 * @param question what it asks ({@code NEEDS_INPUT})
 * @param result   the start of its answer, or why it did not finish ({@code DONE}, {@code FAILED}…)
 * @param costUsd  what all its runs cost so far, as Claude Code reported it
 */
public record TaskEvent(String eventId, long seq, Type type, String taskId, String account, String owner,
                        String state, String progress, Instant at, String title, Integer done, Integer total,
                        String step, List<String> steps, String question, String result, Double costUsd,
                        long seconds) {

    public enum Type {
        QUEUED, STARTED, PROGRESS, NEEDS_INPUT, PAUSED, RESUMED, DONE, FAILED, CANCELLED, INTERRUPTED;

        /** What the account's webhook is told when it does not say: what it was always told. */
        public static final Set<Type> NOTIFIED_BY_DEFAULT = Set.of(DONE, NEEDS_INPUT, FAILED, CANCELLED);
    }

    static final int RESULT_SUMMARY = 500;

    public TaskEvent {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    static TaskEvent of(String eventId, long seq, Type type, Task task, Instant at) {
        var result = task.result();
        if (result != null && result.length() > RESULT_SUMMARY) {
            result = result.substring(0, RESULT_SUMMARY) + "…";
        }
        var ended = type == Type.DONE || type == Type.FAILED || type == Type.CANCELLED || type == Type.INTERRUPTED
                || type == Type.NEEDS_INPUT;
        return new TaskEvent(eventId, seq, type, task.id(), task.account(), task.owner(), task.state().name(),
                task.progress(), at, task.title(), task.done(), task.total(), task.step(), task.steps(),
                type == Type.NEEDS_INPUT ? task.question() : null, ended ? result : null, task.totalCostUsd(),
                task.took().toSeconds());
    }
}
