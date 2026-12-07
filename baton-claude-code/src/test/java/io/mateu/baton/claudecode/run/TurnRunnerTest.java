package io.mateu.baton.claudecode.run;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TurnRunnerTest {

    @TempDir
    Path tmp;

    @Test
    void runs_a_turn_streams_its_events_and_resumes_the_conversation_next_time() throws Exception {
        var runner = new TurnRunner(FakeClaude.answering(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var account = FakeClaude.account("anas", "ana");
        var events = new CopyOnWriteArrayList<TurnEvent>();

        var first = (TurnEvent.Result) runner.run(account, new TurnRunner.Turn("c1", "hello", null, "ana"), events::add);

        assertThat(events).extracting(TurnEvent::type).containsExactly("started", "text", "tool", "result");
        assertThat(first.text()).startsWith("new prompt=hello token=sk-ant-oat-test leak=no home="
                + tmp.resolve("ws").resolve("anas").resolve("home"));
        assertThat(first.usage().inputTokens()).isEqualTo(10);

        var second = (TurnEvent.Result) runner.run(account, new TurnRunner.Turn("c1", "again", null, "ana"), e -> { });
        assertThat(second.text()).startsWith("resume prompt=again");

        var other = (TurnEvent.Result) runner.run(account, new TurnRunner.Turn("c2", "x", null, "ana"), e -> { });
        assertThat(other.text()).startsWith("new ");
        // Nothing secret on disk.
        try (var files = Files.walk(tmp.resolve("ws"))) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                assertThat(Files.readString(file)).doesNotContain("sk-ant-oat-test");
            }
        }
    }

    @Test
    void a_second_message_while_one_runs_is_refused_and_cancel_stops_the_first() throws Exception {
        var runner = new TurnRunner(FakeClaude.slow(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var account = FakeClaude.account("anas", "ana");
        var started = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        var end = pool.submit(() -> runner.run(account, new TurnRunner.Turn("c1", "long", null, "ana"), e -> {
            if (e instanceof TurnEvent.Started) {
                started.countDown();
            }
        }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> runner.run(account, new TurnRunner.Turn("c1", "more", null, "ana"), e -> { }))
                .isInstanceOf(TurnRunner.BusyException.class).hasMessageContaining("previous message");

        assertThat(runner.cancel("anas", "c1")).isTrue();
        var failure = (TurnEvent.Failure) end.get(20, TimeUnit.SECONDS);
        assertThat(failure.message()).contains("cancelled");
        assertThat(runner.cancel("anas", "c1")).isFalse();
        pool.shutdownNow();
    }

    @Test
    void the_account_limit_holds() throws Exception {
        var runner = new TurnRunner(FakeClaude.slow(tmp).toString(), tmp.resolve("ws").toString(), 4, 1);
        // One task at a time, and room for a chat turn beside it: two turns.
        var account = FakeClaude.account("anas", "ana", List.of(), null, 1);
        var started = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        pool.submit(() -> runner.run(account, new TurnRunner.Turn("c1", "long", null, "ana"), e -> started.countDown()));
        pool.submit(() -> runner.run(account, new TurnRunner.Turn("c2", "long", null, "ana"), e -> started.countDown()));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> runner.run(account, new TurnRunner.Turn("c3", "x", null, "ana"), e -> { }))
                .isInstanceOf(TurnRunner.BusyException.class).hasMessageContaining("already running 2");
        runner.cancel("anas", "c1");
        runner.cancel("anas", "c2");
        pool.shutdown();
        pool.awaitTermination(20, TimeUnit.SECONDS);
    }

    @Test
    void a_cli_that_fails_says_why() throws Exception {
        var runner = new TurnRunner(FakeClaude.failing(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var end = runner.run(FakeClaude.account("anas", "ana"), new TurnRunner.Turn("c1", "x", null, "ana"), e -> { });
        assertThat(((TurnEvent.Failure) end).message()).contains("exit code 1").contains("Please run /login");
    }

    @Test
    void a_missing_cli_says_so() {
        var runner = new TurnRunner(tmp.resolve("nope").toString(), tmp.resolve("ws").toString(), 4, 2);
        var end = runner.run(FakeClaude.account("anas", "ana"), new TurnRunner.Turn("c1", "x", null, "ana"), e -> { });
        assertThat(((TurnEvent.Failure) end).message()).contains("could not be started");
        assertThat(runner.version()).isNull();
    }

    @Test
    void the_command_line_carries_the_settings_and_not_the_prompt() {
        var account = new io.mateu.baton.claudecode.account.Account("a", "a", "ana", List.of(), "sonnet", "plan",
                List.of("Read", "Bash(git log:*)"), List.of("Bash(rm:*)"), 7, 5, "Be brief.", false, "tok", null);
        var args = ClaudeCodeCommand.arguments("claude", account, java.util.UUID.randomUUID(), true, "You are mine.");
        assertThat(args).containsSubsequence("-p", "--output-format", "stream-json", "--verbose",
                "--permission-mode", "plan", "--model", "sonnet", "--max-turns", "7",
                "--append-system-prompt", "You are mine.\n\nBe brief.", "--resume");
        assertThat(args.subList(args.indexOf("--allowedTools"), args.size()))
                .containsExactly("--allowedTools", "Read", "Bash(git log:*)");
        assertThat(args).doesNotContain("tok");
    }

    @Test
    void workspace_directories_come_from_the_repository_url_and_ids_cannot_escape() {
        assertThat(Workspace.directoryOf("https://github.com/ana/my-repo.git")).isEqualTo("my-repo");
        assertThat(Workspace.directoryOf("git@github.com:ana/other.git/")).isEqualTo("other");
        assertThatThrownBy(() -> new Workspace(tmp, "../etc")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_process_left_behind_holding_the_output_does_not_keep_the_turn_waiting() throws Exception {
        var runner = new TurnRunner(FakeClaude.leavingAChild(tmp).toString(), tmp.resolve("ws").toString(), 4, 2);
        var account = FakeClaude.account("anas", "ana");
        var started = System.nanoTime();

        var end = runner.run(account, new TurnRunner.Turn("c1", "go", null, "ana"), e -> { });

        assertThat(end).isInstanceOf(TurnEvent.Result.class);
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - started)).isLessThan(java.time.Duration.ofSeconds(15));
    }

    @Test
    void a_turn_runs_with_its_own_model_and_effort_and_the_options_are_checked() {
        var account = FakeClaude.account("anas", "ana", List.of(), "medium", 2);
        var session = java.util.UUID.randomUUID();
        assertThat(ClaudeCodeCommand.arguments("claude", account, session, false, null, null, "fable", "max"))
                .containsSubsequence("--model", "fable", "--effort", "max");
        assertThat(ClaudeCodeCommand.arguments("claude", account, session, false, null))
                .containsSubsequence("--model", "opus", "--effort", "medium");
        assertThat(ClaudeCodeCommand.arguments("claude", FakeClaude.account("a", "b"), session, false, null))
                .doesNotContain("--effort");

        assertThat(ClaudeOptions.model(" claude-opus-4-1 ")).isEqualTo("claude-opus-4-1");
        assertThat(ClaudeOptions.model("claude-sonnet-4-5[1m]")).isEqualTo("claude-sonnet-4-5[1m]");
        assertThat(ClaudeOptions.model("")).isNull();
        assertThatThrownBy(() -> ClaudeOptions.model("-p")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClaudeOptions.model("opus; rm -rf /")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ClaudeOptions.effort("XHigh")).isEqualTo("xhigh");
        assertThat(ClaudeOptions.effort(null)).isNull();
        assertThatThrownBy(() -> ClaudeOptions.effort("0.7")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void an_account_may_run_as_many_turns_as_its_tasks_plus_a_chat() {
        var runner = new TurnRunner("claude", tmp.resolve("ws").toString(), 8, 2);
        assertThat(runner.perAccount(FakeClaude.account("a", "b", List.of(), null, 1))).isEqualTo(2);
        assertThat(runner.perAccount(FakeClaude.account("a", "b", List.of(), null, 4))).isEqualTo(5);
    }
}
