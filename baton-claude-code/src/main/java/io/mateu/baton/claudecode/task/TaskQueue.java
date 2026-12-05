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
 * {@link Task.State#INTERRUPTED}: its session is kept, so asking again in it continues the work.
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

    public TaskQueue(TaskStore store, TurnRunner runner, AccountClient accounts, TaskNotifier notifier,
                     UsageClient usage,
                     @Value("${baton.claude-code.tasks.max-queued:20}") int maxQueued,
                     @Value("${baton.claude-code.tasks.retry-busy:15s}") Duration retryBusy) {
        this.store = store;
        this.runner = runner;
        this.accounts = accounts;
        this.notifier = notifier;
        this.usage = usage;
        this.maxQueued = maxQueued;
        this.retryBusy = retryBusy;
        this.clock = Clock.systemUTC();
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
                null, List.of(), null, null, null, origin);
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

    public Optional<Task> get(String accountId, String id) {
        var running = live.get(id);
        if (running != null && running.account().equals(accountId)) {
            return Optional.of(running);
        }
        return store.get(accountId, id);
    }

    /** How many of the account's tasks are ahead of this one. */
    public int ahead(String accountId, Task task) {
        return (int) list(accountId).stream().filter(t -> !t.state().finished())
                .filter(t -> t.created().isBefore(task.created())).count();
    }

    /**
     * Cancels a task: one waiting never starts, one running is stopped.
     *
     * @return the task as it is now; empty when there is no such task
     */
    public Optional<Task> cancel(String accountId, String id) {
        var found = get(accountId, id);
        if (found.isEmpty() || found.get().state().finished()) {
            return found;
        }
        cancelled.add(id);
        var task = found.get();
        if (task.state() == Task.State.QUEUED) {
            var done = task.ended(Task.State.CANCELLED, "Cancelled before it started.", null, null, clock.instant());
            store.save(done);
            return Optional.of(done);
        }
        if (!runner.cancel(accountId, task.conversation())) {
            // Marked running, but Claude Code is not started yet (the workspace is being prepared,
            // or it waits for a slot): stop it as soon as it is.
            Thread.ofVirtual().start(() -> {
                var deadline = clock.instant().plus(Duration.ofMinutes(10));
                while (live.containsKey(id) && clock.instant().isBefore(deadline)
                        && !runner.cancel(accountId, task.conversation())) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
        }
        return Optional.of(task);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        for (var account : store.accounts()) {
            var tasks = new ArrayList<>(store.list(account));
            tasks.sort((a, b) -> a.created().compareTo(b.created()));
            for (var task : tasks) {
                if (task.state() == Task.State.RUNNING) {
                    store.save(task.ended(Task.State.INTERRUPTED, "baton-claude-code restarted while this "
                                    + "task ran. Its session is kept: ask again in it to continue.",
                            task.usage(), task.costUsd(), clock.instant()));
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
        var tools = new ArrayList<String>();
        var text = new StringBuilder();
        var saved = new Instant[]{clock.instant()};
        TurnEvent end = null;
        try {
            while (end == null && !cancelled.contains(id)) {
                try {
                    end = runner.run(account, new TurnRunner.Turn(task.conversation(), task.message(),
                            task.systemPrompt(), task.origin().who(), account.taskTimeoutMinutes()), event -> {
                        if (event instanceof TurnEvent.Tool tool) {
                            synchronized (tools) {
                                tools.add(tool.summary());
                                if (tools.size() > TOOLS_KEPT) {
                                    tools.removeFirst();
                                }
                            }
                            progress(id, tool.summary(), tools, saved);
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
        if (end instanceof TurnEvent.Result r) {
            finish(account, current, r.error() ? Task.State.FAILED : Task.State.DONE,
                    r.text().isEmpty() ? text.toString() : r.text(), r.usage(), r.costUsd());
        } else if (cancelled.contains(id)) {
            finish(account, current, Task.State.CANCELLED, "Cancelled while it ran.", null, null);
        } else {
            finish(account, current, Task.State.FAILED,
                    end instanceof TurnEvent.Failure f ? f.message() : "The task ended without an answer.", null, null);
        }
    }

    private void progress(String id, String now, List<String> tools, Instant[] saved) {
        var task = live.get(id);
        if (task == null) {
            return;
        }
        List<String> copy;
        synchronized (tools) {
            copy = List.copyOf(tools);
        }
        var updated = task.progressing(now, copy);
        live.put(id, updated);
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
        log.info("Claude Code task {} ended: account={} state={} took={}s tools={}", done.id(), done.account(),
                state, done.took().toSeconds(), done.tools().size());
        usage.report(done);
        if (account != null) {
            notifier.ended(account, done);
        }
    }
}
