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
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static io.mateu.baton.claudecode.task.TaskQueueTest.await;
import static org.assertj.core.api.Assertions.assertThat;

/** What a task said and did, kept per task, append-only, without secrets, for a while. */
class TaskTranscriptsTest {

    @TempDir
    Path tmp;

    final Account account = FakeClaude.account("anas", "ana", List.of(), null, 1);
    final Task.Origin origin = new Task.Origin("sub-ana", "ana", List.of(), null, null, null, null);

    // The fake credentials are put together at run time, so that no secret scanner takes them for real ones.
    static final String ANTHROPIC = "sk-" + "ant-" + "oat01-AbC_d-123";
    static final String GH_PAT = "gh" + "p_" + "0123456789abcdefABCDEF";
    static final String GH_OAUTH = "gh" + "o_" + "0123456789abcdefABCDEF";
    static final String GH_FINE = "github" + "_pat_" + "11ABCDEFG0123456789_abcdefghijklmnop";
    static final String AWS = "AK" + "IA" + "IOSFODNN7EXAMPLE";
    static final String BEARER = "Bear" + "er " + "eyJhbGciOiJIUzI1NiJ9" + "." + "e30.abc";
    static final String KEY = "-----BEGIN OPENSSH " + "PRIVATE KEY-----";

    @Test
    void secrets_are_taken_out() {
        var text = """
                token %s and %s and %s
                %s %s
                Authorization: %s and the account's s3cr3t-value-42
                %s
                b3BlbnNzaC1rZXktdjEAAAAA
                -----END OPENSSH PRIVATE KEY-----
                plain words stay""".formatted(ANTHROPIC, GH_PAT, GH_OAUTH, GH_FINE, AWS, BEARER, KEY);
        var out = TaskTranscripts.redact(text, List.of("s3cr3t-value-42", "short"));
        assertThat(out).doesNotContain(ANTHROPIC, GH_PAT, GH_OAUTH, GH_FINE, AWS, "eyJhbG",
                "s3cr3t", "b3BlbnNz", "BEGIN OPENSSH");
        assertThat(out).contains("Bearer [redacted]", "plain words stay", "token [redacted]");
    }

    @Test
    void a_short_secret_is_not_looked_for() {
        assertThat(TaskTranscripts.redact("a short story", List.of("short"))).isEqualTo("a short story");
    }

    @Test
    void entries_are_appended_and_the_last_ones_read() {
        var transcripts = new TaskTranscripts(tmp, Duration.ofDays(90), Clock.systemUTC());
        var task = queued("t1");
        for (int i = 0; i < 5; i++) {
            transcripts.append(account, task, TaskTranscripts.Kind.TEXT, null, "line " + i, false);
        }
        assertThat(transcripts.read("anas", "t1", 3)).extracting(TaskTranscripts.Entry::text)
                .containsExactly("line 2", "line 3", "line 4");
        assertThat(transcripts.read("anas", "nope", 3)).isEmpty();

        transcripts.delete("anas", "t1");
        assertThat(transcripts.read("anas", "t1", 3)).isEmpty();
    }

    @Test
    void old_transcripts_go() throws Exception {
        var now = Instant.parse("2026-12-01T00:00:00Z");
        var transcripts = new TaskTranscripts(tmp, Duration.ofDays(90), Clock.fixed(now, ZoneOffset.UTC));
        transcripts.append(account, queued("old"), TaskTranscripts.Kind.TEXT, null, "x", false);
        transcripts.append(account, queued("new"), TaskTranscripts.Kind.TEXT, null, "x", false);
        var old = tmp.resolve("anas/tasks/old.transcript.jsonl");
        Files.setLastModifiedTime(old, FileTime.from(now.minus(Duration.ofDays(91))));
        Files.setLastModifiedTime(tmp.resolve("anas/tasks/new.transcript.jsonl"),
                FileTime.from(now.minus(Duration.ofDays(89))));

        assertThat(transcripts.purge()).isEqualTo(1);
        assertThat(old).doesNotExist();
        assertThat(transcripts.read("anas", "new", 10)).hasSize(1);
    }

    @Test
    void a_task_keeps_what_it_was_told_what_it_did_and_how_it_ended_without_secrets() throws Exception {
        var transcripts = new TaskTranscripts(tmp.resolve("ws"), Duration.ofDays(90), Clock.systemUTC());
        var queue = queue(FakeClaude.planning(tmp), transcripts);
        var task = queue.submit(account, origin, "Done with sk-" + "ant-oat-test and " + GH_PAT + ".", null,
                null);
        await(() -> queue.get("anas", task.id()).orElse(null), Task.State.DONE);

        var entries = queue.transcript("anas", task.id(), 100);
        assertThat(entries).extracting(TaskTranscripts.Entry::kind).containsExactly(
                TaskTranscripts.Kind.PROMPT,
                TaskTranscripts.Kind.TOOL, TaskTranscripts.Kind.TOOL_RESULT,
                TaskTranscripts.Kind.TOOL, TaskTranscripts.Kind.TOOL_RESULT,
                TaskTranscripts.Kind.TOOL, TaskTranscripts.Kind.TOOL_RESULT,
                TaskTranscripts.Kind.RESULT);
        assertThat(entries).allSatisfy(e -> {
            assertThat(e.run()).isEqualTo(1);
            assertThat(e.text()).doesNotContain("ant-oat-test", GH_PAT);
        });
        assertThat(entries.get(3).tool()).isEqualTo("Bash");
        assertThat(entries.get(3).text()).isEqualTo("Running mvn test");
        assertThat(entries.get(4).text()).isEqualTo("ok");
        assertThat(entries.getLast().text()).contains("[redacted]");
        var file = tmp.resolve("ws/anas/tasks/" + task.id() + ".transcript.jsonl");
        assertThat(Files.readString(file)).doesNotContain("ant-oat-test", GH_PAT);
        assertThat(queue.list("anas")).hasSize(1);

        queue.remove("anas", task.id(), new TaskQueue.Actor("ana", false));
        assertThat(file).doesNotExist();
    }

    private Task queued(String id) {
        return new Task(id, "anas", "task-" + id, "t", "m", null, Task.State.RUNNING, Instant.now(), null, null,
                null, List.of(), null, null, null, origin);
    }

    private TaskQueue queue(Path claude, TaskTranscripts transcripts) {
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
        return new TaskQueue(store, runner, accounts, new TaskNotifier(null, "", "x@y"), usage, TaskEvents.none(),
                transcripts, 5, Duration.ofMillis(100), Duration.ofSeconds(20));
    }
}
