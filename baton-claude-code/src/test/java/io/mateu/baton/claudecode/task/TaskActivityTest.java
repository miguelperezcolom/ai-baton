package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TaskTools;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.commons.security.ServiceToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.mateu.baton.claudecode.task.TaskQueueTest.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Progress, pause, resume, answer: the task's states and how it moves between them. */
class TaskActivityTest {

    @TempDir
    Path tmp;

    final List<Task> notified = new CopyOnWriteArrayList<>();
    // One task at a time, so the order is what these tests look at; parallel tasks have their own.
    final Account account = FakeClaude.account("anas", "ana", List.of(), null, 1);
    final Task.Origin origin = new Task.Origin("sub-ana", "ana", List.of(), null, null, null, null);
    final TaskQueue.Actor ana = new TaskQueue.Actor("ana", false);

    TaskQueue queue(Path claude) {
        var store = new TaskStore(tmp.resolve("ws").toString());
        var runner = new TurnRunner(claude.toString(), tmp.resolve("ws").toString(), 4, 2);
        runner.setTaskTools(new TaskTools("http://127.0.0.1:1"));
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
            }
        };
        return new TaskQueue(store, runner, accounts, notifier, usage, 5, Duration.ofMillis(100),
                Duration.ofSeconds(20));
    }

    @Test
    void a_task_reports_its_progress_with_its_own_tools() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "All done.", null, null);
        var done = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);

        assertThat(done.result()).isEqualTo("new tools All done.");
        // Finished: the bar is full, whatever the last report said.
        assertThat(done.done()).isEqualTo(3);
        assertThat(done.total()).isEqualTo(3);
        assertThat(done.step()).isEqualTo("Fixing the test");
        // Named in the first report, kept by the next one, which did not repeat them.
        assertThat(done.steps()).containsExactly("Read the code", "Fix the test", "Check");
        assertThat(done.tools()).containsExactly("Progress 0/3: Reading the code", "Running mvn test",
                "Progress 2/3: Fixing the test");
        assertThat(done.needsInput()).isFalse();
        assertThat(done.owner()).isEqualTo("ana");
        assertThat(done.runs()).isEqualTo(1);
    }

    @Test
    void a_task_that_ends_on_a_question_needs_its_owner_and_the_answer_continues_it() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "Should I also bump the version?", null, null);
        var asked = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        assertThat(asked.needsInput()).isTrue();
        assertThat(asked.question()).isEqualTo("new tools Should I also bump the version?");
        assertThat(notified).anyMatch(t -> t.id().equals(task.id()) && t.needsInput());
        assertThat(TaskNotifier.headline(asked)).contains("needs you");

        var queued = queue.answer("anas", task.id(), "Yes, to 1.2.0.", ana).orElseThrow();
        assertThat(queued.state()).isEqualTo(Task.State.QUEUED);
        assertThat(queued.needsInput()).isFalse();

        var answered = await(() -> {
            var t = queue.get("anas", task.id()).orElse(null);
            return t != null && t.runs() == 2 ? t : null;
        }, Task.State.DONE);
        // Same conversation, resumed, told the answer.
        assertThat(answered.result()).isEqualTo("resume tools Yes, to 1.2.0.");
        assertThat(answered.conversation()).isEqualTo(task.conversation());
        assertThat(answered.needsInput()).isFalse();
        assertThat(answered.history()).extracting(Task.Action::what).containsExactly("answered");
        assertThat(answered.totalCostUsd()).isEqualTo(0.04, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void a_finished_task_can_be_followed_up_in_the_same_conversation() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "All done.", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);

        queue.followUp("anas", task.id(), "Also add a test.", new TaskQueue.Actor("github-autopilot", false))
                .orElseThrow();
        var again = await(() -> {
            var t = queue.get("anas", task.id()).orElse(null);
            return t != null && t.runs() == 2 ? t : null;
        }, Task.State.DONE);
        assertThat(again.result()).isEqualTo("resume tools Also add a test.");
        assertThat(again.conversation()).isEqualTo(task.conversation());
        assertThat(again.history()).extracting(Task.Action::what).containsExactly("followed up");
        assertThatThrownBy(() -> queue.followUp("anas", task.id(), " ", ana))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void only_a_task_waiting_for_an_answer_can_be_answered() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "All done.", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        assertThatThrownBy(() -> queue.answer("anas", task.id(), "yes", ana))
                .isInstanceOf(TaskQueue.ConflictException.class);
        assertThat(queue.answer("anas", "nope", "yes", ana)).isEmpty();
    }

    @Test
    void a_running_task_pauses_at_a_safe_point_and_resumes_its_conversation() throws Exception {
        var claude = FakeClaude.working(tmp);
        var queue = queue(claude);
        var task = queue.submit(account, origin, "long job", null, null);
        await(() -> {
            var t = queue.get("anas", task.id()).orElse(null);
            return t != null && t.tools().size() == 1 ? t : null;
        }, Task.State.RUNNING);

        // The tool is at work: the pause waits for it.
        var pausing = queue.pause("anas", task.id(), ana).orElseThrow();
        assertThat(pausing.state()).isEqualTo(Task.State.RUNNING);
        assertThat(pausing.progress()).startsWith("Pausing");
        assertThatThrownBy(() -> queue.pause("anas", task.id(), ana)).isInstanceOf(TaskQueue.ConflictException.class);

        var paused = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.PAUSED);
        assertThat(Files.exists(tmp.resolve("ws").resolve("anas").resolve("home").resolve("tool-finished")))
                .as("the tool in flight finished before the pause").isTrue();
        assertThat(paused.ended()).isNull();
        assertThat(paused.tools()).containsExactly("Running sleep 1");
        assertThat(paused.history()).extracting(Task.Action::what).containsExactly("paused");
        assertThat(notified).isEmpty();
        assertThatThrownBy(() -> queue.pause("anas", task.id(), ana)).isInstanceOf(TaskQueue.ConflictException.class);
        assertThatThrownBy(() -> queue.answer("anas", task.id(), "x", ana))
                .isInstanceOf(TaskQueue.ConflictException.class);

        // Resumed: back in the queue, the same conversation, told to carry on.
        Files.writeString(claude, FakeClaude.planningScript());
        var queued = queue.resume("anas", task.id(), null, ana).orElseThrow();
        assertThat(queued.state()).isEqualTo(Task.State.QUEUED);
        var resumed = await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        assertThat(resumed.result()).isEqualTo("resume tools " + Task.RESUME_DEFAULT);
        assertThat(resumed.runs()).isEqualTo(2);
        assertThat(resumed.started()).isEqualTo(paused.started());
        assertThat(resumed.history()).extracting(Task.Action::what).containsExactly("paused", "resumed");
        assertThat(resumed.tools()).startsWith("Running sleep 1");
    }

    @Test
    void a_waiting_task_paused_does_not_start_until_resumed_with_an_instruction() throws Exception {
        var queue = queue(FakeClaude.slow(tmp));
        var running = queue.submit(account, origin, "first", null, null);
        var waiting = queue.submit(account, origin, "second", null, null);
        await(() -> queue.get("anas", running.id()).orElse(null), Task.State.RUNNING);

        var paused = queue.pause("anas", waiting.id(), ana).orElseThrow();
        assertThat(paused.state()).isEqualTo(Task.State.PAUSED);
        assertThat(queue.ahead("anas", running)).isZero();
        queue.cancel("anas", running.id());
        await(() -> queue.get("anas", running.id()).orElse(null), Task.State.CANCELLED);
        Thread.sleep(300);
        assertThat(queue.get("anas", waiting.id()).orElseThrow().state()).isEqualTo(Task.State.PAUSED);
        assertThat(queue.get("anas", waiting.id()).orElseThrow().started()).isNull();

        Files.writeString(tmp.resolve("claude-slow"), FakeClaude.planningScript());
        queue.resume("anas", waiting.id(), "Only the first module.", ana);
        var done = await(() -> queue.get("anas", waiting.id()).orElse(null), Task.State.DONE);
        // It had never started: a new conversation, told the instruction.
        assertThat(done.result()).isEqualTo("new tools Only the first module.");
    }

    @Test
    void what_has_ended_cannot_be_paused_or_resumed_and_a_paused_task_can_be_cancelled() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "All done.", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        assertThatThrownBy(() -> queue.pause("anas", task.id(), ana))
                .isInstanceOf(TaskQueue.ConflictException.class).hasMessageContaining("ended");
        assertThatThrownBy(() -> queue.resume("anas", task.id(), null, ana))
                .isInstanceOf(TaskQueue.ConflictException.class);
        assertThat(queue.pause("anas", "nope", ana)).isEmpty();

        var slow = queue(FakeClaude.slow(tmp));
        var first = slow.submit(account, origin, "a", null, null);
        var second = slow.submit(account, origin, "b", null, null);
        slow.pause("anas", second.id(), ana);
        var cancelled = slow.cancel("anas", second.id(), new TaskQueue.Actor("root", true)).orElseThrow();
        assertThat(cancelled.state()).isEqualTo(Task.State.CANCELLED);
        assertThat(cancelled.history()).extracting(Task.Action::what, Task.Action::who, Task.Action::admin)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("paused", "ana", false),
                        org.assertj.core.groups.Tuple.tuple("cancelled", "root", true));
        assertThatThrownBy(() -> slow.resume("anas", second.id(), null, ana))
                .isInstanceOf(TaskQueue.ConflictException.class);
        slow.cancel("anas", first.id());
        // Let the queue record the stop before the temporary folder is deleted.
        await(() -> slow.get("anas", first.id()).orElse(null), Task.State.CANCELLED);
    }

    @Test
    void an_interrupted_task_can_be_resumed() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var store = new TaskStore(tmp.resolve("ws").toString());
        var now = java.time.Instant.now();
        store.save(new Task("dead0001", "anas", "task-dead0001", "old", "old", null, Task.State.INTERRUPTED,
                now.minusSeconds(60), now.minusSeconds(50), now.minusSeconds(40), null, List.of(), "restarted",
                null, null, origin));
        queue.resume("anas", "dead0001", null, ana);
        var done = await(() -> queue.get("anas", "dead0001").orElse(null), Task.State.DONE);
        assertThat(done.result()).isEqualTo("new tools " + Task.RESUME_DEFAULT);
    }
}
