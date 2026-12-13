package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.run.TurnEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A background task: something asked of an account's Claude Code that runs whether or not anyone
 * is watching, one after another per account, and is kept (on the account's volume) after it ends.
 *
 * <p>A task can run more than once, always in the same Claude Code conversation: after a pause
 * (resumed), after a restart (interrupted, then resumed) or after it asked something (answered).
 *
 * @param conversation the Claude Code session it runs in: its own unless the caller named one
 * @param title        the first line of the message, short, for lists and notifications
 * @param progress     what it is doing now (the last tool), or why it waits
 * @param result       Claude Code's answer, or why it did not finish
 * @param origin       who asked and for which agent: what its usage is recorded against
 * @param owner        the account's owner when it was asked: who sees it in their activity
 * @param done         steps finished, as Claude Code last reported them; null without a plan
 * @param total        steps in its plan; null without a plan
 * @param step         the step it is on, as it said
 * @param needsInput   it ended with a question only the owner can answer
 * @param question     that question
 * @param followUp     what its next run is told: a resume instruction or the owner's answer; null
 *                     for the first run, which is told {@code message}
 * @param runs         how many times it has started
 * @param totalCostUsd what all its runs cost, as Claude Code reported it ({@code costUsd} is the
 *                     last run's, which is what is reported as usage)
 * @param history      who paused, resumed, answered or cancelled it, and when
 * @param model        the Claude Code model it asked for ({@code --model}); null for the account's
 * @param effort       the effort it asked for ({@code --effort}); null for the account's
 * @param worktree     whether it runs in a work tree of its own ({@code worktrees/{id}}, on branch
 *                     {@code baton/task-{id}}); false for tasks from before that, which run in the
 *                     account's work tree, where their conversation is
 * @param repository   the one repository of the account it works on (its directory in the work
 *                     tree); null for all of them
 * @param steps        the names of the steps of its plan, as it last reported them; empty when it
 *                     did not name them (then only {@code done}/{@code total} are known)
 */
public record Task(String id, String account, String conversation, String title, String message,
                   String systemPrompt, State state, Instant created, Instant started, Instant ended,
                   String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                   Origin origin, String owner, Integer done, Integer total, String step, boolean needsInput,
                   String question, String followUp, int runs, Double totalCostUsd, List<Action> history,
                   String model, String effort, boolean worktree, String repository, List<String> steps) {

    public enum State {
        QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED, INTERRUPTED;

        /** Ended: it does not run again unless resumed (interrupted) or answered. */
        public boolean finished() {
            return this == DONE || this == FAILED || this == CANCELLED || this == INTERRUPTED;
        }
    }

    /**
     * Who asked, as their token said, and the agent it was asked through (null when asked directly).
     *
     * @param link   where it came from, for a person to open: the issue or the commit that started
     *               it; null when it was asked directly
     * @param source that place in a few words ({@code issue owner/repo#3}); null with no link
     */
    public record Origin(String subject, String username, List<String> roles, String tenant,
                         String agentId, String llmId, String model, String link, String source) {

        public Origin {
            roles = roles == null ? List.of() : List.copyOf(roles);
        }

        /** Asked directly, or from before tasks said where they came from. */
        public Origin(String subject, String username, List<String> roles, String tenant,
                      String agentId, String llmId, String model) {
            this(subject, username, roles, tenant, agentId, llmId, model, null, null);
        }

        public String who() {
            return username != null ? username : subject;
        }
    }

    /**
     * Something a person did to the task. {@code admin} is true when it was not its owner but an
     * activity administrator: support acting on someone else's task is always on the record.
     */
    public record Action(Instant at, String who, String what, boolean admin, String note) {
    }

    public static final String RESUME_DEFAULT = "Carry on where you left off.";

    public Task {
        tools = tools == null ? List.of() : List.copyOf(tools);
        usage = usage == null ? TurnEvent.Usage.none() : usage;
        history = history == null ? List.of() : List.copyOf(history);
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    /** Before a task said the names of its steps. */
    public Task(String id, String account, String conversation, String title, String message,
                String systemPrompt, State state, Instant created, Instant started, Instant ended,
                String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                Origin origin, String owner, Integer done, Integer total, String step, boolean needsInput,
                String question, String followUp, int runs, Double totalCostUsd, List<Action> history,
                String model, String effort, boolean worktree, String repository) {
        this(id, account, conversation, title, message, systemPrompt, state, created, started, ended, progress,
                tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question, followUp,
                runs, totalCostUsd, history, model, effort, worktree, repository, null);
    }

    /** Before a task could be given one repository. */
    public Task(String id, String account, String conversation, String title, String message,
                String systemPrompt, State state, Instant created, Instant started, Instant ended,
                String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                Origin origin, String owner, Integer done, Integer total, String step, boolean needsInput,
                String question, String followUp, int runs, Double totalCostUsd, List<Action> history,
                String model, String effort, boolean worktree) {
        this(id, account, conversation, title, message, systemPrompt, state, created, started, ended, progress,
                tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question, followUp,
                runs, totalCostUsd, history, model, effort, worktree, null);
    }

    /** As it was before task work trees, model and effort. */
    public Task(String id, String account, String conversation, String title, String message,
                String systemPrompt, State state, Instant created, Instant started, Instant ended,
                String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                Origin origin, String owner, Integer done, Integer total, String step, boolean needsInput,
                String question, String followUp, int runs, Double totalCostUsd, List<Action> history) {
        this(id, account, conversation, title, message, systemPrompt, state, created, started, ended, progress,
                tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question, followUp,
                runs, totalCostUsd, history, null, null, false);
    }

    /** As it was before activity: no owner, plan, question or history. */
    public Task(String id, String account, String conversation, String title, String message,
                String systemPrompt, State state, Instant created, Instant started, Instant ended,
                String progress, List<String> tools, String result, TurnEvent.Usage usage, Double costUsd,
                Origin origin) {
        this(id, account, conversation, title, message, systemPrompt, state, created, started, ended, progress,
                tools, result, usage, costUsd, origin, null, null, null, null, false, null, null, 0, costUsd, null);
    }

    static String titleOf(String message) {
        var first = message == null ? "" : message.strip().lines().findFirst().orElse("");
        return first.length() > 80 ? first.substring(0, 79) + "…" : first;
    }

    /** The branch it works on, in each repository; null when it runs in the account's work tree. */
    public String branch() {
        return worktree ? io.mateu.baton.claudecode.run.Workspace.branchOf(id) : null;
    }

    /** Asked to run with this model and effort, in a work tree of its own. */
    Task isolated(String withModel, String withEffort) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question,
                followUp, runs, totalCostUsd, history, withModel, withEffort, true, repository);
    }

    /** On that one repository of the account (its directory), or on all of them (null). */
    Task on(String repositoryDirectory) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question,
                followUp, runs, totalCostUsd, history, model, effort, worktree, repositoryDirectory, steps);
    }

    /** Since it first started, until it ended (or now). */
    public Duration took() {
        if (started == null) {
            return Duration.ZERO;
        }
        var until = ended != null ? ended : Instant.now();
        return until.isBefore(started) ? Duration.ZERO : Duration.between(started, until);
    }

    private static Double plus(Double a, Double b) {
        if (a == null) {
            return b;
        }
        return b == null ? a : Double.valueOf(a + b);
    }

    /** What its next run is told. */
    String prompt() {
        return followUp != null ? followUp : message;
    }

    Task running(Instant at) {
        return new Task(id, account, conversation, title, message, systemPrompt, State.RUNNING, created,
                started != null ? started : at, null, "Starting…", tools, result, usage, costUsd, origin, owner,
                done, total, step, false, null, followUp, runs + 1, totalCostUsd, history, model, effort, worktree,
                repository);
    }

    Task progressing(String now, List<String> toolsSoFar) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                now, toolsSoFar, result, usage, costUsd, origin, owner, done, total, step, needsInput, question,
                followUp, runs, totalCostUsd, history, model, effort, worktree, repository, steps);
    }

    /**
     * @param named the steps' names when the report gave them; null keeps the ones known, as long as
     *              the plan still has as many steps
     */
    Task planned(Integer stepsDone, Integer stepCount, String now, List<String> named) {
        var plan = named != null && !named.isEmpty() ? named
                : stepCount != null && stepCount == this.steps.size() ? this.steps : List.<String>of();
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, owner, stepsDone, stepCount, now, needsInput,
                question, followUp, runs, totalCostUsd, history, model, effort, worktree, repository, plan);
    }

    Task asking(String q) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, q,
                followUp, runs, totalCostUsd, history, model, effort, worktree, repository, steps);
    }

    Task ended(State end, String text, TurnEvent.Usage used, Double cost, Instant at) {
        var spent = plus(totalCostUsd, cost);
        // Asked, and it said so: either with needs_input, or by ending on a question.
        var q = end == State.DONE ? (question != null ? question : QuestionDetector.question(text)) : null;
        return new Task(id, account, conversation, title, message, systemPrompt, end, created, started, at, null,
                tools, text, used, cost, origin, owner, end == State.DONE && total != null ? total : done, total,
                step, q != null, q, null, runs, spent, history, model, effort, worktree, repository, steps);
    }

    /** Stopped at a safe point, its conversation kept: it waits to be resumed. */
    Task paused(String why, TurnEvent.Usage used, Double cost, Instant at) {
        var spent = plus(totalCostUsd, cost);
        return new Task(id, account, conversation, title, message, systemPrompt, State.PAUSED, created, started,
                null, why, tools, result, used, cost, origin, owner, done, total, step, false, null, followUp, runs,
                spent, history, model, effort, worktree, repository, steps);
    }

    /** Back in the queue, to continue the same conversation with {@code next}. */
    Task requeued(String next) {
        return new Task(id, account, conversation, title, message, systemPrompt, State.QUEUED, created, started,
                null, null, tools, result, usage, costUsd, origin, owner, done, total, step, false, null, next, runs,
                totalCostUsd, history, model, effort, worktree, repository, steps);
    }

    Task with(Action action) {
        var all = new ArrayList<>(history);
        all.add(action);
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, owner, done, total, step, needsInput, question,
                followUp, runs, totalCostUsd, all, model, effort, worktree, repository, steps);
    }

    Task ownedBy(String who) {
        return new Task(id, account, conversation, title, message, systemPrompt, state, created, started, ended,
                progress, tools, result, usage, costUsd, origin, who, done, total, step, needsInput, question,
                followUp, runs, totalCostUsd, history, model, effort, worktree, repository, steps);
    }
}
