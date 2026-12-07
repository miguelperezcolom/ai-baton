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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The background tasks: asked for, queued per account, run one after another by Claude Code
 * whether or not anyone is still connected, and kept after they end.
 *
 * <p>One worker per account, so an account's tasks never run at the same time as each other (they
 * share a work tree). A chat turn can still run beside one, within the account's limit; when the
 * account is at its limit the task waits for a free slot instead of failing.
 *
 * <p>After a restart, queued tasks are queued again and a task that was running is marked
 * {@link Task.State#INTERRUPTED}: its session is kept, so resuming it continues the work.
 *
 * <p><b>Pause, resume, answer.</b> A task is paused at a safe point ({@link TurnRunner#pause}): its
 * Claude Code process stops, its conversation is kept. Resuming it, or answering the question it
 * ended with, puts it back at the end of its account's queue, and its next run continues the same
 * conversation, told the instruction or the answer. So the queue's rule holds: one run at a time
 * per account, in the order they were (re)queued.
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
    private final Map<String, ExecutorService> workers = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private final Map<String, Task> live = new ConcurrentHashMap<>();
    /** Running tasks asked to pause, and who asked. */
    private final Map<String, Actor> pausing = new ConcurrentHashMap<>();
    private final Map<String, String> owners = new ConcurrentHashMap<>();
    private final Duration pauseWait;

    @org.springframework.beans.factory.annotation.Autowired
    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage,
                     @Value("${baton.claude-code.tasks.max-queued:20}") int maxQueued,
                     @Value("${baton.claude-code.tasks.retry-busy:15s}") Duration retryBusy,
                     @Value("${baton.claude-code.tasks.pause-wait:2m}") Duration pauseWait) {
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

    /** Queues a task; it starts when the account's earlier ones are done. */
    public Task submit(Account account, Task.Origin origin, String message, String conversation, String systemPrompt) {
        var waiting = store.list(account.id()).stream().filter(t -> t.state() == Task.State.QUEUED).count();
        if (waiting >= maxQueued) {
            throw new FullException("Claude Code account '" + account.id() + "' already has " + waiting
                    + " tasks waiting. Wait for some to finish, or cancel some.");
        }
        var id = UUID.randomUUID().toString().substring(0, 8);
        var task = new Task(id, account.id(),
                conversation == null || conversation.isBlank() ? "task-" + id : conversation,
                Task.titleOf(message), message, systemPrompt, Task.State.QUEUED, clock.instant(), null, null,
                null, List.of(), null, null, null, origin).ownedBy(account.owner());
        store.save(task);
        log.info("Claude Code task {} queued: account={} caller={} promptChars={}", id, account.id(), origin.who(),
                message.length());
        enqueue(account.id(), id);
        return task;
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

    /** How many of the account's tasks will run before this one. */
    public int ahead(String accountId, Task task) {
        return (int) list(accountId).stream()
                .filter(t -> t.state() == Task.State.QUEUED || t.state() == Task.State.RUNNING)
                .filter(t -> !t.id().equals(task.id()))
                .filter(t -> t.state() == Task.State.RUNNING || t.created().isBefore(task.created())).count();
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
            store.save(done);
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
                store.save(paused);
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

    /** Saves what a live update gave; when the run had just ended (none), what is stored stays. */
    private Task save(Task updated, Task fallback) {
        if (updated != null) {
            store.save(updated);
            return updated;
        }
        return fallback;
    }

    private Task requeue(Task task, String next) {
        var queued = task.requeued(next);
        store.save(queued);
        enqueue(task.account(), task.id());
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
                    store.save(task.ended(Task.State.INTERRUPTED, "baton-claude-code restarted while this "
                                    + "task ran. Its conversation is kept: resume it to continue.",
                            task.usage(), null, clock.instant()));
                    log.info("Claude Code task {} was running at shutdown: interrupted", task.id());
                } else if (task.state() == Task.State.QUEUED) {
                    enqueue(account, task.id());
                }
            }
        }
    }

    private void enqueue(String accountId, String id) {
        workers.computeIfAbsent(accountId, a -> Executors.newSingleThreadExecutor(
                Thread.ofVirtual().name("claude-code-tasks-" + a).factory())).submit(() -> run(accountId, id));
    }

    void run(String accountId, String id) {
        var found = store.get(accountId, id);
        if (found.isEmpty() || found.get().state() != Task.State.QUEUED || cancelled.contains(id)) {
            return;
        }
        Account account;
        try {
            account = accounts.get(accountId);
        } catch (AccountClient.AccountUnavailableException e) {
            finish(null, found.get().running(clock.instant()), Task.State.FAILED, e.getMessage(), null, null);
            return;
        }
        var task = found.get().running(clock.instant());
        live.put(id, task);
        store.save(task);
        var tools = new ArrayList<String>(task.tools());
        var text = new StringBuilder();
        var saved = new Instant[]{clock.instant()};
        var reader = new ProgressReader();
        TurnEvent end = null;
        try {
            while (end == null && !cancelled.contains(id) && !pausing.containsKey(id)) {
                try {
                    end = runner.run(account, new TurnRunner.Turn(task.conversation(), task.prompt(),
                            task.systemPrompt(), task.origin().who(), account.taskTimeoutMinutes(), true), event -> {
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
                                live.computeIfPresent(id, (k, t) -> t.planned(reading.done(), reading.total(),
                                        reading.step()));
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
            store.save(paused);
            live.remove(id);
            log.info("Claude Code task {} paused: account={} took={}s", id, accountId, paused.took().toSeconds());
        } else {
            finish(account, current, Task.State.FAILED,
                    end instanceof TurnEvent.Failure f ? f.message() : "The task ended without an answer.", null, null);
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
            store.save(updated);
        }
    }

    private void finish(Account account, Task task, Task.State state, String result, TurnEvent.Usage used,
                        Double cost) {
        var done = task.ended(state, result, used, cost, clock.instant());
        store.save(done);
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
