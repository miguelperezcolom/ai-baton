package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.commons.security.ServiceToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static io.mateu.baton.claudecode.task.TaskQueueTest.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tasks of one account at the same time, each in its own work tree, with its own model and effort. */
class TaskParallelTest {

    @TempDir
    Path tmp;

    Account account = FakeClaude.account("anas", "ana", List.of(), null, 2);
    final Task.Origin origin = new Task.Origin("sub-ana", "ana", List.of(), null, null, null, null);
    final TaskQueue.Actor ana = new TaskQueue.Actor("ana", false);

    TaskQueue queue(Path claude) {
        var store = new TaskStore(tmp.resolve("ws").toString());
        var runner = new TurnRunner(claude.toString(), tmp.resolve("ws").toString(), 8, 2);
        var accounts = new AccountClient("http://cp.invalid", new ServiceToken("t"), Duration.ofSeconds(30)) {
            @Override
            public Account get(String id) {
                return account;
            }
        };
        var notifier = new TaskNotifier(null, "", "x@y") {
            @Override
            public void ended(Account a, Task task) {
            }
        };
        var usage = new UsageClient("http://cp.invalid", new ServiceToken("t")) {
            @Override
            public void report(Task task) {
            }
        };
        return new TaskQueue(store, runner, accounts, notifier, usage, 10, Duration.ofMillis(100));
    }

    Path go() {
        return tmp.resolve("ws").resolve("anas").resolve("home").resolve("go");
    }

    @Test
    void up_to_the_accounts_limit_run_at_once_and_the_rest_wait_in_order() throws Exception {
        var queue = queue(FakeClaude.where(tmp));
        var a = queue.submit(account, origin, "wait", null, null);
        var b = queue.submit(account, origin, "wait", null, null);
        var c = queue.submit(account, origin, "wait", null, null);
        assertThat(queue.ahead("anas", a)).isZero();
        assertThat(queue.ahead("anas", b)).isZero();
        assertThat(queue.ahead("anas", c)).isEqualTo(1);

        await(() -> queue.get("anas", a.id()).orElse(null), Task.State.RUNNING);
        await(() -> queue.get("anas", b.id()).orElse(null), Task.State.RUNNING);
        Thread.sleep(300);
        assertThat(queue.get("anas", c.id()).orElseThrow().state()).isEqualTo(Task.State.QUEUED);

        Files.createDirectories(go().getParent());
        Files.writeString(go(), "");
        var doneA = await(() -> queue.get("anas", a.id()).orElse(null), Task.State.DONE);
        var doneB = await(() -> queue.get("anas", b.id()).orElse(null), Task.State.DONE);
        var doneC = await(() -> queue.get("anas", c.id()).orElse(null), Task.State.DONE);
        // Each in its own work tree, on its own branch.
        assertThat(doneA.result()).contains("cwd=" + tmp.resolve("ws/anas/worktrees/" + a.id()).toRealPath());
        assertThat(doneB.result()).contains("cwd=" + tmp.resolve("ws/anas/worktrees/" + b.id()).toRealPath());
        assertThat(doneA.branch()).isEqualTo("baton/task-" + a.id());
        assertThat(doneC.started()).isAfterOrEqualTo(doneA.ended().isBefore(doneB.ended()) ? doneA.ended() : doneB.ended());
    }

    @Test
    void a_task_runs_with_the_model_and_effort_it_asked_for_or_the_accounts() throws Exception {
        account = FakeClaude.account("anas", "ana", List.of(), "low", 2);
        var queue = queue(FakeClaude.where(tmp));
        var asked = queue.submit(account, origin, "go", null, null, "sonnet", "HIGH");
        var defaults = queue.submit(account, origin, "go", null, null);

        assertThat(asked.model()).isEqualTo("sonnet");
        assertThat(asked.effort()).isEqualTo("high");
        var a = await(() -> queue.get("anas", asked.id()).orElse(null), Task.State.DONE);
        var d = await(() -> queue.get("anas", defaults.id()).orElse(null), Task.State.DONE);
        assertThat(a.result()).contains("--model sonnet --effort high");
        assertThat(d.result()).contains("--model opus --effort low");

        assertThatThrownBy(() -> queue.submit(account, origin, "x", null, null, "--dangerously-skip-permissions", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> queue.submit(account, origin, "x", null, null, "opus", "extreme"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("low, medium, high, xhigh, max");
    }

    @Test
    void a_task_in_a_conversation_that_already_exists_goes_on_in_the_accounts_work_tree() throws Exception {
        var queue = queue(FakeClaude.where(tmp));
        var fresh = queue.submit(account, origin, "go", "new-one", null);
        // A chat conversation, which Claude Code keeps for the account's work tree.
        var workspace = new io.mateu.baton.claudecode.run.Workspace(tmp.resolve("ws"), "anas");
        workspace.markStarted(workspace.session("anas", "chat-1"));
        var second = queue.submit(account, origin, "go", "chat-1", null);

        assertThat(fresh.worktree()).isTrue();
        assertThat(second.worktree()).isFalse();
        await(() -> queue.get("anas", fresh.id()).orElse(null), Task.State.DONE);
        var done = await(() -> queue.get("anas", second.id()).orElse(null), Task.State.DONE);
        assertThat(done.result()).contains("cwd=" + tmp.resolve("ws/anas/work").toRealPath() + " ");
        assertThat(done.branch()).isNull();
    }

    @Test
    void a_task_that_has_ended_can_be_removed_with_its_work_tree_one_still_going_cannot() throws Exception {
        var queue = queue(FakeClaude.where(tmp));
        var running = queue.submit(account, origin, "wait", null, null);
        await(() -> queue.get("anas", running.id()).orElse(null), Task.State.RUNNING);
        assertThatThrownBy(() -> queue.remove("anas", running.id(), ana))
                .isInstanceOf(TaskQueue.ConflictException.class).hasMessageContaining("cancel it first");

        queue.cancel("anas", running.id(), ana);
        // Await the end before the temporary folder is deleted.
        await(() -> queue.get("anas", running.id()).orElse(null), Task.State.CANCELLED);
        assertThat(tmp.resolve("ws/anas/worktrees/" + running.id())).isDirectory();

        var removed = queue.remove("anas", running.id(), ana).orElseThrow();
        assertThat(removed.kept()).isEmpty();
        assertThat(tmp.resolve("ws/anas/worktrees/" + running.id())).doesNotExist();
        assertThat(queue.get("anas", running.id())).isEmpty();
        assertThat(queue.remove("anas", running.id(), ana)).isEmpty();
    }

    @Test
    void a_task_may_work_on_one_repository_of_the_account() throws Exception {
        account = FakeClaude.account("anas", "ana", List.of("https://example.invalid/a.git",
                "https://example.invalid/b.git"), null, 2);
        for (var name : List.of("a", "b")) {
            var repo = tmp.resolve("ws/anas/work").resolve(name);
            Files.createDirectories(repo);
            git(repo, "init", "--quiet");
            Files.writeString(repo.resolve("f.txt"), name);
            git(repo, "add", "f.txt");
            git(repo, "commit", "--quiet", "-m", name);
        }
        var queue = queue(FakeClaude.where(tmp));
        assertThatThrownBy(() -> queue.submit(account, origin, "x", null, null, null, null, "c"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not one of the repositories");

        var task = queue.submit(account, origin, "go", null, null, null, null, "https://example.invalid/b.git");

        assertThat(task.repository()).isEqualTo("b");
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        var tree = tmp.resolve("ws/anas/worktrees/" + task.id());
        assertThat(tree.resolve("b/f.txt")).hasContent("b");
        assertThat(tree.resolve("a")).doesNotExist();
    }

    static void git(Path dir, String... args) throws Exception {
        var command = new java.util.ArrayList<>(List.of("git", "-c", "user.name=T", "-c", "user.email=t@t"));
        command.addAll(List.of(args));
        var p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        var out = new String(p.getInputStream().readAllBytes());
        if (p.waitFor() != 0) {
            throw new AssertionError(out);
        }
    }

    @Test
    void a_cancel_that_races_the_start_wins() throws Exception {
        var queue = queue(FakeClaude.slow(tmp));
        for (int i = 0; i < 10; i++) {
            var task = queue.submit(account, origin, "long job", null, null);
            // At once: while the task is taken from the queue, its work tree made or Claude Code started.
            queue.cancel("anas", task.id(), ana);
            var stopped = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.CANCELLED);
            assertThat(stopped.ended()).isNotNull();
        }
    }
}
