package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.commons.security.ServiceToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class TaskQueueTest {

    @TempDir
    Path tmp;

    final List<Task> notified = new CopyOnWriteArrayList<>();
    final List<Task> reported = new CopyOnWriteArrayList<>();
    // One task at a time, so the order is what these tests look at; parallel tasks have their own.
    final Account account = FakeClaude.account("anas", "ana", List.of(), null, 1);
    final Task.Origin origin = new Task.Origin("sub-ana", "ana", List.of("dev"), null, "my-code",
            "claude-code:anas", "opus");

    TaskStore store;

    TaskQueue queue(Path claude) {
        store = new TaskStore(tmp.resolve("ws").toString());
        var runner = new TurnRunner(claude.toString(), tmp.resolve("ws").toString(), 4, 2);
        var accounts = new AccountClient("http://cp.invalid", new ServiceToken("t"), Duration.ofSeconds(30)) {
            @Override
            public Account get(String id) {
                return account;
            }
        };
        var notifier = new TaskNotifier(null, "", "x@y") {
            @Override
            public void ended(Account a, Task task) {
                notified.add(task);
            }
        };
        var usage = new UsageClient("http://cp.invalid", new ServiceToken("t")) {
            @Override
            public void report(Task task) {
                reported.add(task);
            }
        };
        return new TaskQueue(store, runner, accounts, notifier, usage, 5, Duration.ofMillis(100));
    }

    static Task await(Supplier<Task> task, Task.State state) throws InterruptedException {
        var deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            var now = task.get();
            if (now != null && now.state() == state) {
                return now;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Task never reached " + state + ": " + task.get());
    }

    @Test
    void a_task_runs_in_the_background_and_is_kept_reported_and_notified() throws Exception {
        var queue = queue(FakeClaude.answering(tmp));

        var task = queue.submit(account, origin, "Fix the build", null, null);
        assertThat(task.state()).isEqualTo(Task.State.QUEUED);
        assertThat(task.title()).isEqualTo("Fix the build");
        assertThat(task.conversation()).isEqualTo("task-" + task.id());

        var done = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        assertThat(done.result()).startsWith("new prompt=Fix the build");
        assertThat(done.tools()).containsExactly("Running git status");
        assertThat(done.usage().inputTokens()).isEqualTo(10);
        // Kept on disk: a fresh store reads it.
        assertThat(new TaskStore(tmp.resolve("ws").toString()).get("anas", task.id()).orElseThrow().state())
                .isEqualTo(Task.State.DONE);
        assertThat(notified).extracting(Task::id).containsExactly(task.id());
        assertThat(reported).extracting(Task::id).containsExactly(task.id());
    }

    @Test
    void an_accounts_tasks_run_one_after_another() throws Exception {
        var queue = queue(FakeClaude.answering(tmp));
        var first = queue.submit(account, origin, "one", null, null);
        var second = queue.submit(account, origin, "two", null, null);

        var a = await(() -> queue.get("anas", first.id()).orElse(null), Task.State.DONE);
        var b = await(() -> queue.get("anas", second.id()).orElse(null), Task.State.DONE);
        assertThat(b.started()).isAfterOrEqualTo(a.ended());
        assertThat(queue.list("anas")).extracting(Task::id).containsExactly(second.id(), first.id());
    }

    @Test
    void cancel_stops_a_running_task_and_drops_a_waiting_one() throws Exception {
        var queue = queue(FakeClaude.slow(tmp));
        var running = queue.submit(account, origin, "long job", null, null);
        var waiting = queue.submit(account, origin, "next job", null, null);
        assertThat(queue.ahead("anas", waiting)).isEqualTo(1);
        await(() -> queue.get("anas", running.id()).orElse(null), Task.State.RUNNING);

        assertThat(queue.cancel("anas", waiting.id()).orElseThrow().state()).isEqualTo(Task.State.CANCELLED);
        queue.cancel("anas", running.id());

        var stopped = await(() -> queue.get("anas", running.id()).orElse(null), Task.State.CANCELLED);
        assertThat(stopped.ended()).isNotNull();
        Thread.sleep(300);
        assertThat(queue.get("anas", waiting.id()).orElseThrow().started()).isNull();
        assertThat(queue.cancel("anas", "nope")).isEmpty();
    }

    @Test
    void after_a_restart_waiting_tasks_run_and_a_running_one_is_marked_interrupted() throws Exception {
        var queue = queue(FakeClaude.answering(tmp));
        var now = Instant.now();
        var wasRunning = new Task("aaaa1111", "anas", "task-aaaa1111", "old", "old", null, Task.State.RUNNING,
                now.minusSeconds(60), now.minusSeconds(50), null, "Running mvn test", List.of(), null, null, null, origin);
        var wasQueued = new Task("bbbb2222", "anas", "task-bbbb2222", "queued", "queued", null, Task.State.QUEUED,
                now.minusSeconds(40), null, null, null, List.of(), null, null, null, origin);
        store.save(wasRunning);
        store.save(wasQueued);

        queue.recover();

        assertThat(store.get("anas", "aaaa1111").orElseThrow().state()).isEqualTo(Task.State.INTERRUPTED);
        var ran = await(() -> queue.get("anas", "bbbb2222").orElse(null), Task.State.DONE);
        assertThat(ran.result()).startsWith("new prompt=queued");
    }

    @Test
    void the_notification_says_what_happened() {
        var now = Instant.now();
        var task = new Task("cafe0001", "anas", "c", "Fix the build", "m", null, Task.State.DONE, now,
                now.minusSeconds(600), now, null, List.of(), "All green.", null, null, origin);
        assertThat(Task.titleOf("  Fix the build\nand tell me what it was")).isEqualTo("Fix the build");
        assertThat(TaskNotifier.headline(task)).isEqualTo("Claude Code task cafe0001 finished (10 min): Fix the build");
    }
}
