package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.TurnEvent;
import io.mateu.baton.claudecode.run.TurnRunner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The background tasks: asked for, queued per account, run one after another by Claude Code
 * whether or not anyone is still connected, and kept after they end.
 *
 * <p>Each task runs in a work tree of its own ({@code worktrees/{id}}: a git worktree of each
 * repository, on branch {@code baton/task-{id}}), so up to the account's {@code maxConcurrentTasks}
 * run at once; beyond that they wait, first queued first started. Chat turns keep the account's own
 * work tree. When the account is at its turn limit a task waits for a free slot instead of failing.
 *
 * <p>After a restart, queued tasks are queued again and a task that was running is marked
 * {@link Task.State#INTERRUPTED}: its session is kept, so resuming it continues the work.
 *
 * <p><b>Pause, resume, answer.</b> A task is paused at a safe point ({@link TurnRunner#pause}): its
 * Claude Code process stops, its conversation is kept. Resuming it, or answering the question it
 * ended with, puts it back at the end of its account's queue, and its next run continues the same
 * conversation, in its own work tree, told the instruction or the answer. So the queue's rule
 * holds: at most {@code maxConcurrentTasks} runs at a time per account, started in the order they
 * were (re)queued.
 *
 * <p><b>Removing</b> a task that has ended deletes it and its work tree; nothing done is lost
 * silently ({@link io.mateu.baton.claudecode.run.Workspace#removeTask}).
 */
@Component
@Slf4j
public class TaskQueue {

    private static final Duration SAVE_EVERY = Duration.ofSeconds(5);
    private static final int TOOLS_KEPT = 200;

    private final TaskStore store;
    private final TurnRunner runner;
    private final AccountClient accounts;
    private final TaskNotifier notifier;
    private final UsageClient usage;
    private final int maxQueued;
    private final Duration retryBusy;
    private final Clock clock;
    private final Map<String, Lane> lanes = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private final Map<String, Task> live = new ConcurrentHashMap<>();
    /** Running tasks asked to pause, and who asked. */
    private final Map<String, Actor> pausing = new ConcurrentHashMap<>();
    private final Map<String, String> owners = new ConcurrentHashMap<>();
    private final Duration pauseWait;
    private final TaskEvents events;
    private final TaskTranscripts transcripts;

    @org.springframework.beans.factory.annotation.Autowired
    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage, TaskEvents events, TaskTranscripts transcripts,
                     @Value("${baton.claude-code.tasks.max-queued:20}") int maxQueued,
                     @Value("${baton.claude-code.tasks.retry-busy:15s}") Duration retryBusy,
                     @Value("${baton.claude-code.tasks.pause-wait:2m}") Duration pauseWait) {
        this.events = events;
        this.transcripts = transcripts;
        this.store = store;
        this.runner = runner;
        this.accounts = accounts;
        this.notifier = notifier;
        this.usage = usage;
        this.maxQueued = maxQueued;
        this.retryBusy = retryBusy;
        this.pauseWait = pauseWait;
        this.clock = Clock.systemUTC();
    }

    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage, int maxQueued, Duration retryBusy) {
        this(store, runner, accounts, notifier, usage, maxQueued, retryBusy, Duration.ofMinutes(2));
    }

    /** Publishing no events. */
    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage, int maxQueued, Duration retryBusy, Duration pauseWait) {
        this(store, runner, accounts, notifier, usage, TaskEvents.none(), maxQueued, retryBusy, pauseWait);
    }

    /** Keeping no transcripts. */
    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage, TaskEvents events, int maxQueued, Duration retryBusy, Duration pauseWait) {
        this(store, runner, accounts, notifier, usage, events, TaskTranscripts.none(), maxQueued, retryBusy,
                pauseWait);
    }

    /** What the task said and did, its last {@code limit} entries. */
    public List<TaskTranscripts.Entry> transcript(String accountId, String id, int limit) {
        return transcripts.read(accountId, id, limit);
    }

    /**
     * Every change of a task goes through here: saved, and told to {@link TaskEvents}, which works out
     * whether it is an event and publishes it.
     */
    private void persist(Task task) {
        var before = store.get(task.account(), task.id()).orElse(null);
        store.save(task);
        events.changed(before, task);
    }

    /** A change of a running task that is not saved yet (its plan, its question): an event all the same. */
    private void changedLive(Task task) {
        if (task != null) {
            events.changed(null, task);
        }
    }

    /** Who did something to a task: its owner (or a service of theirs), or an activity administrator. */
    public record Actor(String who, boolean admin) {
    }

    /** What was asked does not fit the state the task is in (pausing a task that is done…). */
    public static class ConflictException extends RuntimeException {
        public ConflictException(String message) {
            super(message);
        }
    }

    /** The account already has as many tasks waiting as it may. */
    public static class FullException extends RuntimeException {
        public FullException(String message) {
            super(message);
        }
    }

    /**
     * An account's tasks waiting to start, in order, and how many of them run now. Guarded by itself.
     * {@code limit} is the account's {@code maxConcurrentTasks}, as last read.
     */
    private static final class Lane {
        final String account;
        final java.util.ArrayDeque<String> waiting = new java.util.ArrayDeque<>();
        int running;
        int limit = Account.DEFAULT_MAX_CONCURRENT_TASKS;

        Lane(String account) {
            this.account = account;
        }
    }

    /** What removing a task left behind on purpose: a worktree or a branch with work on it. */
    public record Removal(Task task, List<String> kept) {
    }

    /** Queues a task, with the account's model and effort. */
    public Task submit(Account account, Task.Origin origin, String message, String conversation, String systemPrompt) {
        return submit(account, origin, message, conversation, systemPrompt, null, null);
    }

    /**
     * Queues a task; it starts when the account has a free task slot and the ones queued before it
     * have started.
     *
     * @param model  {@code --model} for it (an alias or a full id); null for the account's
     * @param effort {@code --effort} for it ({@code low}…{@code max}); null for the account's
     * @throws IllegalArgumentException when the model or the effort is not one
     */
    public Task submit(Account account, Task.Origin origin, String message, String conversation, String systemPrompt,
                       String model, String effort) {
        return submit(account, origin, message, conversation, systemPrompt, model, effort, null);
    }

    /**
     * As above, on one repository of the account (its git URL or its directory name; null for all of
     * them).
     *
     * @throws IllegalArgumentException also when the repository is not one of the account's
     */
    public Task submit(Account account, Task.Origin origin, String message, String conversation, String systemPrompt,
                       String model, String effort, String repository) {
        var only = repositoryOf(account, repository);
        var useModel = io.mateu.baton.claudecode.run.ClaudeOptions.model(model);
        var useEffort = io.mateu.baton.claudecode.run.ClaudeOptions.effort(effort);
        var waiting = store.list(account.id()).stream().filter(t -> t.state() == Task.State.QUEUED).count();
        if (waiting >= maxQueued) {
            throw new FullException("Claude Code account '" + account.id() + "' already has " + waiting
                    + " tasks waiting. Wait for some to finish, or cancel some.");
        }
        var id = UUID.randomUUID().toString().substring(0, 8);
        var task = new Task(id, account.id(),
                conversation == null || conversation.isBlank() ? "task-" + id : conversation,
                Task.titleOf(message), message, systemPrompt, Task.State.QUEUED, clock.instant(), null, null,
                null, List.of(), null, null, null, origin).ownedBy(account.owner()).isolated(useModel, useEffort);
        if (conversation != null && !conversation.isBlank() && runner.started(account.id(), conversation)) {
            // A conversation that already exists lives in the account's work tree: it can only go on there.
            task = new Task(task.id(), task.account(), task.conversation(), task.title(), task.message(),
                    task.systemPrompt(), task.state(), task.created(), null, null, null, List.of(), null, null, null,
                    origin, task.owner(), null, null, null, false, null, null, 0, null, null, useModel, useEffort,
                    false);
        }
        task = task.on(only);
        persist(task);
        log.info("Claude Code task {} queued: account={} caller={} promptChars={} model={} effort={} worktree={} "
                        + "repository={}", id, account.id(), origin.who(), message.length(), useModel, useEffort,
                task.worktree(), only);
        enqueue(account.id(), id, account.maxConcurrentTasks());
        return task;
    }

    /** The directory of the account's repository named by its URL or its directory; null for none. */
    static String repositoryOf(Account account, String repository) {
        if (repository == null || repository.isBlank()) {
            return null;
        }
        var asked = repository.strip();
        for (var url : account.repositories()) {
            var dir = io.mateu.baton.claudecode.run.Workspace.directoryOf(url);
            if (url.equals(asked) || dir.equals(asked)) {
                return dir;
            }
        }
        throw new IllegalArgumentException("'" + asked + "' is not one of the repositories of Claude Code account '"
                + account.id() + "'.");
    }

    /** The account's tasks, newest first, a running one as it is now. */
    public List<Task> list(String accountId) {
        return store.list(accountId).stream().map(t -> live.getOrDefault(t.id(), t)).toList();
    }

    /** Every account's tasks, newest first, each with its owner. */
    public List<Task> all() {
        var out = new ArrayList<Task>();
        for (var account : store.accounts()) {
            for (var task : list(account)) {
                out.add(task.owner() != null ? task : task.ownedBy(ownerOf(account)));
            }
        }
        out.sort((a, b) -> b.created().compareTo(a.created()));
        return out;
    }

    /**
     * The owner of an account, for tasks asked before tasks said whose they were: read once from
     * the control plane. Null when it cannot be read: then only an administrator sees them.
     */
    private String ownerOf(String accountId) {
        // "" remembers an account that could not be read, so a page refreshing does not ask again.
        var known = owners.computeIfAbsent(accountId, id -> {
            try {
                var owner = accounts.get(id).owner();
                return owner == null ? "" : owner;
            } catch (RuntimeException e) {
                return "";
            }
        });
        return known.isEmpty() ? null : known;
    }

    public Optional<Task> get(String accountId, String id) {
        var running = live.get(id);
        if (running != null && running.account().equals(accountId)) {
            return Optional.of(running);
        }
        return store.get(accountId, id);
    }

    /**
     * How many of the account's tasks have to end before this one starts: none while there is a free
     * slot for it.
     */
    public int ahead(String accountId, Task task) {
        var before = list(accountId).stream()
                .filter(t -> t.state() == Task.State.QUEUED || t.state() == Task.State.RUNNING)
                .filter(t -> !t.id().equals(task.id()))
                .filter(t -> t.state() == Task.State.RUNNING || t.created().isBefore(task.created())).count();
        return (int) Math.max(0, before - limit(accountId) + 1);
    }

    private int limit(String accountId) {
        var lane = lanes.get(accountId);
        if (lane == null) {
            return Account.DEFAULT_MAX_CONCURRENT_TASKS;
        }
        synchronized (lane) {
            return lane.limit;
        }
    }

    /**
     * Removes a task that has ended, and its work tree. What it did is not lost silently: changes
     * left uncommitted are committed to its branch, and a branch with commits on no other branch is
     * kept ({@link io.mateu.baton.claudecode.run.Workspace#removeTask}); {@link Removal#kept} says what was.
     *
     * @throws ConflictException when it has not ended: cancel it first
     */
    public synchronized Optional<Removal> remove(String accountId, String id, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        var task = found.get();
        if (!task.state().finished()) {
            throw new ConflictException("Task " + id + " is " + task.state().name().toLowerCase()
                    + ": cancel it first, then remove it.");
        }
        List<String> kept = List.of();
        if (task.worktree()) {
            Account account;
            try {
                account = accounts.get(accountId);
            } catch (AccountClient.AccountUnavailableException e) {
                throw new ConflictException("Task " + id + " is kept: its work tree cannot be cleaned up now ("
                        + e.getMessage() + ").");
            }
            try {
                kept = runner.removeTaskTree(account, id);
            } catch (java.io.IOException e) {
                throw new ConflictException("Task " + id + " is kept: its work tree could not be removed ("
                        + e.getMessage() + ").");
            }
        }
        store.delete(accountId, id);
        transcripts.delete(accountId, id);
        log.info("Claude Code task {} removed: account={} by={} admin={} kept={}", id, accountId,
                actor == null ? null : actor.who(), actor != null && actor.admin(), kept);
        return Optional.of(new Removal(task, kept));
    }

    /**
     * Cancels a task: one waiting or paused never runs again, one running is stopped.
     *
     * @return the task as it is now; empty when there is no such task
     */
    public Optional<Task> cancel(String accountId, String id) {
        return cancel(accountId, id, null);
    }

    public synchronized Optional<Task> cancel(String accountId, String id, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty() || found.get().state().finished()) {
            return found;
        }
        cancelled.add(id);
        var task = found.get();
        if (task.state() == Task.State.QUEUED || task.state() == Task.State.PAUSED) {
            var done = record(task, actor, "cancelled", null).ended(Task.State.CANCELLED,
                    task.state() == Task.State.PAUSED
                    ? "Cancelled while it was paused." : "Cancelled before it started.", null, null, clock.instant());
            persist(done);
            cancelled.remove(id);
            return Optional.of(done);
        }
        var stopping = save(live.computeIfPresent(id, (k, t) -> record(t, actor, "cancelled", null)), task);
        stopWhenStarted(accountId, task, () -> runner.cancel(accountId, task.conversation()));
        return Optional.of(stopping);
    }

    /**
     * Pauses a task. One waiting is set aside and does not start; one running stops at its next
     * safe point (no tool at work), keeping its conversation.
     *
     * @throws ConflictException when it is already paused or has ended
     */
    public synchronized Optional<Task> pause(String accountId, String id, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty()) {
            return found;
        }
        var task = found.get();
        switch (task.state()) {
            case QUEUED -> {
                var paused = record(task, actor, "paused", null).paused("Paused before it started.",
                        task.usage(), null, clock.instant());
                persist(paused);
                return Optional.of(paused);
            }
            case RUNNING -> {
                if (pausing.containsKey(id) || cancelled.contains(id)) {
                    throw new ConflictException("Task " + id + " is already stopping.");
                }
                pausing.put(id, actor == null ? new Actor(null, false) : actor);
                // Atomically with the run's own updates, so neither loses the other's.
                var stopping = save(live.computeIfPresent(id, (k, t) -> record(t, actor, "paused", null)
                        .progressing("Pausing at the next safe point…", t.tools())), task);
                stopWhenStarted(accountId, task, () -> runner.pause(accountId, task.conversation(), pauseWait));
                return Optional.of(stopping);
            }
            case PAUSED -> throw new ConflictException("Task " + id + " is already paused.");
            default -> throw new ConflictException("Task " + id + " has ended (" + task.state().name().toLowerCase()
                    + "): there is nothing to pause.");
        }
    }

    /**
     * Resumes a paused (or interrupted) task: back at the end of its account's queue, to continue
     * the same conversation, told {@code instruction} or {@link Task#RESUME_DEFAULT}.
     *
     * @throws ConflictException when it is not paused or interrupted
     */
    public synchronized Optional<Task> resume(String accountId, String id, String instruction, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty()) {
            return found;
        }
        var task = found.get();
        if (task.state() != Task.State.PAUSED && task.state() != Task.State.INTERRUPTED) {
            throw new ConflictException(task.needsInput()
                    ? "Task " + id + " is waiting for an answer, not paused: answer it instead."
                    : "Task " + id + " is " + task.state().name().toLowerCase() + ", not paused: only a paused "
                    + "or interrupted task can be resumed.");
        }
        var text = instruction == null || instruction.isBlank() ? Task.RESUME_DEFAULT : instruction.strip();
        return Optional.of(requeue(record(task, actor, "resumed", instruction), text));
    }

    /**
     * Answers the question a task ended with: it runs again in the same conversation, told the
     * answer.
     *
     * @throws ConflictException when it is not waiting for an answer
     */
    public synchronized Optional<Task> answer(String accountId, String id, String answer, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty()) {
            return found;
        }
        var task = found.get();
        if (task.state() != Task.State.DONE || !task.needsInput()) {
            throw new ConflictException("Task " + id + " is not waiting for an answer.");
        }
        if (answer == null || answer.isBlank()) {
            throw new IllegalArgumentException("An answer needs some text.");
        }
        return Optional.of(requeue(record(task, actor, "answered", null), answer.strip()));
    }

    /**
     * Carries a task on with something new to say, whatever way it ended: the answer to its question,
     * or an instruction to a paused, interrupted, finished or failed one. It runs again in the same
     * conversation and work tree. What the GitHub autopilot does with a comment on work it already did.
     *
     * @throws ConflictException when it is waiting or running: it has not ended yet
     */
    public synchronized Optional<Task> followUp(String accountId, String id, String text, Actor actor) {
        var found = get(accountId, id);
        if (found.isEmpty()) {
            return found;
        }
        var task = found.get();
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("A follow-up needs some text.");
        }
        return switch (task.state()) {
            case QUEUED, RUNNING -> throw new ConflictException("Task " + id + " has not ended yet.");
            case DONE, FAILED, CANCELLED, PAUSED, INTERRUPTED ->
                    Optional.of(requeue(record(task, actor, "followed up", null), text.strip()));
        };
    }

    /** Saves what a live update gave; when the run had just ended (none), what is stored stays. */
    private Task save(Task updated, Task fallback) {
        if (updated != null) {
            persist(updated);
            return updated;
        }
        return fallback;
    }

    private Task requeue(Task task, String next) {
        var queued = task.requeued(next);
        persist(queued);
        enqueue(task.account(), task.id(), currentLimit(task.account()));
        log.info("Claude Code task {} queued again: account={}", task.id(), task.account());
        return queued;
    }

    private Task record(Task task, Actor actor, String what, String note) {
        if (actor == null) {
            return task;
        }
        if (actor.admin()) {
            log.info("Claude Code task {} of account {} {} by activity administrator {}", task.id(), task.account(),
                    what, actor.who());
        }
        return task.with(new Task.Action(clock.instant(), actor.who(), what, actor.admin(),
                note == null || note.isBlank() ? null : note.strip()));
    }

    /**
     * Stops a running task with {@code stop}; when Claude Code is not started yet (the workspace is
     * being prepared, or it waits for a slot), as soon as it is.
     */
    private void stopWhenStarted(String accountId, Task task, java.util.function.BooleanSupplier stop) {
        if (stop.getAsBoolean()) {
            return;
        }
        Thread.ofVirtual().start(() -> {
            var deadline = clock.instant().plus(Duration.ofMinutes(10));
            while (live.containsKey(task.id()) && clock.instant().isBefore(deadline) && !stop.getAsBoolean()) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        for (var account : store.accounts()) {
            var tasks = new ArrayList<>(store.list(account));
            tasks.sort((a, b) -> a.created().compareTo(b.created()));
            for (var task : tasks) {
                if (task.state() == Task.State.RUNNING) {
                    persist(task.ended(Task.State.INTERRUPTED, "baton-claude-code restarted while this "
                                    + "task ran. Its conversation is kept: resume it to continue.",
                            task.usage(), null, clock.instant()));
                    log.info("Claude Code task {} was running at shutdown: interrupted", task.id());
                } else if (task.state() == Task.State.QUEUED) {
                    enqueue(account, task.id(), currentLimit(account));
                }
            }
        }
    }

    /** The account's {@code maxConcurrentTasks} as the control plane says now; null when it cannot say. */
    private Integer currentLimit(String accountId) {
        try {
            return accounts.get(accountId).maxConcurrentTasks();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void enqueue(String accountId, String id, Integer limit) {
        var lane = lanes.computeIfAbsent(accountId, Lane::new);
        synchronized (lane) {
            if (limit != null) {
                lane.limit = Math.max(1, limit);
            }
            if (!lane.waiting.contains(id)) {
                lane.waiting.add(id);
            }
        }
        pump(lane);
    }

    /** Starts what the lane has room for, first queued first. */
    private void pump(Lane lane) {
        synchronized (lane) {
            while (lane.running < lane.limit && !lane.waiting.isEmpty()) {
                var id = lane.waiting.poll();
                lane.running++;
                Thread.ofVirtual().name("claude-code-task-" + id).start(() -> {
                    try {
                        run(lane.account, id);
                    } finally {
                        synchronized (lane) {
                            lane.running--;
                        }
                        pump(lane);
                    }
                });
            }
        }
    }

    void run(String accountId, String id) {
        if (store.get(accountId, id).map(t -> t.state() != Task.State.QUEUED).orElse(true) || cancelled.contains(id)) {
            return;
        }
        Account account;
        try {
            account = accounts.get(accountId);
        } catch (AccountClient.AccountUnavailableException e) {
            synchronized (this) {
                var found = store.get(accountId, id);
                if (found.isPresent() && found.get().state() == Task.State.QUEUED) {
                    finish(null, found.get().running(clock.instant()), Task.State.FAILED, e.getMessage(), null, null);
                }
            }
            return;
        }
        var lane = lanes.get(accountId);
        if (lane != null) {
            synchronized (lane) {
                lane.limit = account.maxConcurrentTasks();
            }
        }
        Task task;
        // With cancel and pause, which read and write the same task: one cancelled or paused while it
        // is taken from the queue does not start, and one that starts is seen running by them.
        synchronized (this) {
            var found = store.get(accountId, id);
            if (found.isEmpty() || found.get().state() != Task.State.QUEUED || cancelled.contains(id)) {
                return;
            }
            task = found.get().running(clock.instant());
            live.put(id, task);
            persist(task);
        }
        var tools = new ArrayList<String>(task.tools());
        var text = new StringBuilder();
        var saved = new Instant[]{clock.instant()};
        var reader = new ProgressReader();
        TurnEvent end = null;
        transcripts.append(account, task, TaskTranscripts.Kind.PROMPT, null, task.prompt(), false);
        var said = new StringBuilder();
        try {
            while (end == null && !cancelled.contains(id) && !pausing.containsKey(id)) {
                try {
                    end = runner.run(account, new TurnRunner.Turn(task.conversation(), task.prompt(),
                            task.systemPrompt(), task.origin().who(), account.taskTimeoutMinutes(), true,
                            task.worktree() ? task.id() : null, task.model(), task.effort(),
                            task.worktree() ? task.repository() : null), event -> {
                        record(account, task, event, said);
                        if (event instanceof TurnEvent.Tool tool) {
                            synchronized (tools) {
                                tools.add(tool.summary());
                                if (tools.size() > TOOLS_KEPT) {
                                    tools.removeFirst();
                                }
                            }
                            progress(id, tool.summary(), tools, saved);
                        } else if (event instanceof TurnEvent.Signal signal) {
                            var reading = reader.read(signal);
                            if (reading != null) {
                                changedLive(live.computeIfPresent(id, (k, t) -> t.planned(reading.done(),
                                        reading.total(), reading.step(), reading.steps())));
                            }
                            if (reader.question() != null) {
                                live.computeIfPresent(id, (k, t) -> t.asking(reader.question()));
                            }
                        } else if (event instanceof TurnEvent.Text t) {
                            text.append(t.text());
                        }
                    });
                } catch (TurnRunner.BusyException e) {
                    progress(id, "Waiting: " + e.getMessage(), tools, saved);
                    Thread.sleep(retryBusy);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.error("Claude Code task {} failed", id, e);
            end = new TurnEvent.Failure("The task failed: " + e.getMessage());
        }
        flush(account, task, said);
        if (end instanceof TurnEvent.Result r) {
            transcripts.append(account, task, TaskTranscripts.Kind.RESULT, null, r.text(), r.error());
        } else if (end instanceof TurnEvent.Failure f) {
            transcripts.append(account, task, TaskTranscripts.Kind.FAILURE, null, f.message(), true);
        }
        var current = live.getOrDefault(id, task);
        var pausedBy = pausing.remove(id);
        if (end instanceof TurnEvent.Result r) {
            // Finished before the pause took effect: it is simply done.
            finish(account, current, r.error() ? Task.State.FAILED : Task.State.DONE,
                    r.text().isEmpty() ? text.toString() : r.text(), r.usage(), r.costUsd());
        } else if (cancelled.contains(id)) {
            finish(account, current, Task.State.CANCELLED, "Cancelled while it ran.", null, null);
        } else if (pausedBy != null) {
            var paused = current.paused("Paused" + (pausedBy.who() == null ? "" : " by " + pausedBy.who())
                    + ". Resume it to carry on.", null, null, clock.instant());
            persist(paused);
            live.remove(id);
            log.info("Claude Code task {} paused: account={} took={}s", id, accountId, paused.took().toSeconds());
        } else {
            finish(account, current, Task.State.FAILED,
                    end instanceof TurnEvent.Failure f ? f.message() : "The task ended without an answer.", null, null);
        }
    }

    /**
     * Into the transcript: the text Claude Code writes in pieces goes in as one entry, when something
     * else happens; tools and their results as they come. The final answer is written when the run ends.
     */
    private void record(Account account, Task task, TurnEvent event, StringBuilder said) {
        if (event instanceof TurnEvent.Text t) {
            said.append(t.text());
        } else if (event instanceof TurnEvent.Tool tool) {
            flush(account, task, said);
            transcripts.append(account, task, TaskTranscripts.Kind.TOOL, tool.name(), tool.summary(), false);
        } else if (event instanceof TurnEvent.ToolResult result) {
            flush(account, task, said);
            transcripts.append(account, task, TaskTranscripts.Kind.TOOL_RESULT, null, result.content(),
                    result.error());
        }
    }

    private void flush(Account account, Task task, StringBuilder said) {
        if (!said.isEmpty()) {
            transcripts.append(account, task, TaskTranscripts.Kind.TEXT, null, said.toString(), false);
            said.setLength(0);
        }
    }

    private void progress(String id, String now, List<String> tools, Instant[] saved) {
        List<String> copy;
        synchronized (tools) {
            copy = List.copyOf(tools);
        }
        var said = pausing.containsKey(id) ? "Pausing at the next safe point… (" + now + ")" : now;
        var updated = live.computeIfPresent(id, (k, t) -> t.progressing(said, copy));
        if (updated == null) {
            return;
        }
        if (Duration.between(saved[0], clock.instant()).compareTo(SAVE_EVERY) >= 0) {
            saved[0] = clock.instant();
            persist(updated);
        }
    }

    private void finish(Account account, Task task, Task.State state, String result, TurnEvent.Usage used,
                        Double cost) {
        var done = task.ended(state, result, used, cost, clock.instant());
        persist(done);
        live.remove(task.id());
        cancelled.remove(task.id());
        log.info("Claude Code task {} ended: account={} state={} needsInput={} took={}s tools={}", done.id(),
                done.account(), state, done.needsInput(), done.took().toSeconds(), done.tools().size());
        usage.report(done);
        if (account != null) {
            notifier.ended(account, done);
        }
    }
}
