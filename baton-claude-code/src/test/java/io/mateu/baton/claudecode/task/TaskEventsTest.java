package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TaskTools;
import io.mateu.baton.claudecode.run.TurnRunner;
import io.mateu.baton.commons.security.ServiceToken;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.mateu.baton.claudecode.task.TaskQueueTest.await;
import static org.assertj.core.api.Assertions.assertThat;

/** Every change of a task, as an event, in order, to every sink. */
class TaskEventsTest {

    @TempDir
    Path tmp;

    final Account account = FakeClaude.account("anas", "ana", List.of(), null, 1);
    final Task.Origin origin = new Task.Origin("sub-ana", "ana", List.of(), null, null, null, null);
    final List<TaskEvent> got = new CopyOnWriteArrayList<>();

    TaskQueue queue(Path claude, TaskEventSink... more) {
        var store = new TaskStore(tmp.resolve("ws").toString());
        var runner = new TurnRunner(claude.toString(), tmp.resolve("ws").toString(), 4, 2);
        runner.setTaskTools(new TaskTools("http://127.0.0.1:1"));
        var accounts = new AccountClient("http://cp.invalid", new ServiceToken("t"), Duration.ofSeconds(30)) {
            @Override
            public Account get(String id) {
                return account;
            }
        };
        var usage = new UsageClient("http://cp.invalid", new ServiceToken("t")) {
            @Override
            public void report(Task task) {
            }
        };
        var sinks = new java.util.ArrayList<TaskEventSink>(List.of(got::add));
        sinks.addAll(List.of(more));
        return new TaskQueue(store, runner, accounts, new TaskNotifier(null, "", "x@y"), usage,
                new TaskEvents(sinks), 5, Duration.ofMillis(100), Duration.ofSeconds(20));
    }

    void awaitEvents(int n) throws InterruptedException {
        var deadline = Instant.now().plusSeconds(10);
        while (got.size() < n && Instant.now().isBefore(deadline)) {
            Thread.sleep(20);
        }
    }

    @Test
    void a_task_that_plans_and_finishes_tells_each_step_in_order() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "All done.", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        awaitEvents(5);

        assertThat(got).extracting(TaskEvent::type).containsExactly(TaskEvent.Type.QUEUED, TaskEvent.Type.STARTED,
                TaskEvent.Type.PROGRESS, TaskEvent.Type.PROGRESS, TaskEvent.Type.DONE);
        assertThat(got).extracting(TaskEvent::seq).isSorted().doesNotHaveDuplicates();
        assertThat(got).extracting(TaskEvent::eventId).doesNotHaveDuplicates();
        assertThat(got).allSatisfy(e -> {
            assertThat(e.taskId()).isEqualTo(task.id());
            assertThat(e.owner()).isEqualTo("ana");
        });
        var planned = got.get(2);
        assertThat(planned.done()).isZero();
        assertThat(planned.total()).isEqualTo(3);
        assertThat(planned.steps()).containsExactly("Read the code", "Fix the test", "Check");
        assertThat(got.get(3).done()).isEqualTo(2);
        assertThat(got.getLast().result()).isEqualTo("new tools All done.");
        assertThat(got.getLast().state()).isEqualTo("DONE");
    }

    @Test
    void a_question_a_pause_a_resume_and_a_cancel_are_events_too() throws Exception {
        var queue = queue(FakeClaude.planning(tmp));
        var task = queue.submit(account, origin, "Shall I?", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        awaitEvents(5);
        assertThat(got.getLast().type()).isEqualTo(TaskEvent.Type.NEEDS_INPUT);
        assertThat(got.getLast().question()).isEqualTo("new tools Shall I?");

        var ana = new TaskQueue.Actor("ana", false);
        queue.answer("anas", task.id(), "Yes.", ana);
        await(() -> {
            var t = queue.get("anas", task.id()).orElse(null);
            return t != null && t.runs() == 2 ? t : null;
        }, Task.State.DONE);
        awaitEvents(10);
        assertThat(got.subList(5, 10)).extracting(TaskEvent::type).containsExactly(TaskEvent.Type.RESUMED,
                TaskEvent.Type.STARTED, TaskEvent.Type.PROGRESS, TaskEvent.Type.PROGRESS, TaskEvent.Type.DONE);

        var slow = queue(FakeClaude.slow(tmp));
        got.clear();
        var first = slow.submit(account, origin, "a", null, null);
        var second = slow.submit(account, origin, "b", null, null);
        await(() -> slow.get("anas", first.id()).orElse(null), Task.State.RUNNING);
        slow.pause("anas", second.id(), ana);
        slow.resume("anas", second.id(), null, ana);
        slow.cancel("anas", second.id(), ana);
        slow.cancel("anas", first.id(), ana);
        await(() -> slow.get("anas", first.id()).orElse(null), Task.State.CANCELLED);
        Thread.sleep(200);
        assertThat(got.stream().filter(e -> e.taskId().equals(second.id())).map(TaskEvent::type).toList())
                .containsExactly(TaskEvent.Type.QUEUED, TaskEvent.Type.PAUSED, TaskEvent.Type.RESUMED,
                        TaskEvent.Type.CANCELLED);
        assertThat(got.stream().filter(e -> e.taskId().equals(first.id())).map(TaskEvent::type).toList())
                .containsExactly(TaskEvent.Type.QUEUED, TaskEvent.Type.STARTED, TaskEvent.Type.CANCELLED);
    }

    @Test
    void a_restart_tells_that_a_running_task_was_interrupted() {
        var queue = queue(tmp.resolve("unused"));
        var now = Instant.now();
        new TaskStore(tmp.resolve("ws").toString()).save(new Task("dead0001", "anas", "task-dead0001", "old", "old",
                null, Task.State.RUNNING, now, now, null, null, List.of(), null, null, null, origin));
        queue.recover();
        assertThat(new TaskEvents(List.of()).changed(null, null)).isNull();
        assertThat(TaskEvents.typeOf(null, new TaskStore(tmp.resolve("ws").toString()).get("anas", "dead0001")
                .orElseThrow())).isEqualTo(TaskEvent.Type.INTERRUPTED);
    }

    @Test
    void the_kafka_sink_sends_each_event_as_json_keyed_by_its_task() throws Exception {
        var producer = new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
        var queue = queue(FakeClaude.planning(tmp), new KafkaTaskEventSink(producer, "baton.task-events"));
        var task = queue.submit(account, origin, "All done.", null, null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);
        awaitEvents(5);
        Thread.sleep(200);

        assertThat(producer.history()).hasSize(5).allSatisfy(r -> {
            assertThat(r.topic()).isEqualTo("baton.task-events");
            assertThat(r.key()).isEqualTo(task.id());
        });
        assertThat(producer.history().getFirst().value()).contains("\"type\":\"QUEUED\"")
                .contains("\"taskId\":\"" + task.id() + "\"").doesNotContain("All done.\",\"systemPrompt");
        assertThat(producer.history().getLast().value()).contains("\"type\":\"DONE\"");
    }

    @Test
    void the_webhook_is_told_the_types_the_account_asks_for_and_by_default_what_it_always_was() {
        assertThat(account.notifies("DONE")).isTrue();
        assertThat(account.notifies("NEEDS_INPUT")).isTrue();
        assertThat(account.notifies("PROGRESS")).isFalse();
        var chatty = new Account("x", "x", "ana", List.of(), null, null, null, null, null, 1, null, false, "t", null,
                0, null, "https://hook.invalid", false, List.of(), List.of(), List.of(), null, 0,
                List.of("PROGRESS", "STARTED"));
        assertThat(chatty.notifies("PROGRESS")).isTrue();
        assertThat(chatty.notifies("DONE")).isFalse();
        var t = new Task("t1", "x", "c", "t", "m", null, Task.State.DONE, Instant.now(), null, null, null, List.of(),
                "Which one?", null, null, origin).asking("Which one?");
        assertThat(TaskNotifier.typeOf(t.ended(Task.State.DONE, "Which one?", null, null, Instant.now())))
                .isEqualTo("NEEDS_INPUT");
    }
}
