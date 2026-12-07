package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs one turn: a {@code claude -p} process in the account's workspace, its stream-json output read
 * line by line and passed on as {@link TurnEvent}s.
 *
 * <p><b>One turn per conversation at a time</b> (a second is refused with {@link BusyException}, not
 * queued: two processes writing the same session would corrupt it), and at most
 * {@code max-turns-per-account} per account and {@code max-turns} in total.
 *
 * <p>A turn ends with exactly one {@link TurnEvent.Result} or {@link TurnEvent.Failure}: when it
 * runs out of time, is cancelled, or the CLI exits without a result, the failure says which.
 */
@Component
@Slf4j
public class TurnRunner {

    private static final int STDERR_TAIL = 4_000;
    private static final Duration GRACE = Duration.ofSeconds(10);
    private static final Duration SAFE_POINT_GRACE = Duration.ofMillis(1500);

    private final String binary;
    private final Path workspaces;
    private final Semaphore total;
    private final int perAccount;
    private final Map<String, Semaphore> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, Running> running = new ConcurrentHashMap<>();
    private final Extensions extensions;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "claude-code-timeouts");
        t.setDaemon(true);
        return t;
    });

    public TurnRunner(@Value("${baton.claude-code.binary:claude}") String binary,
                      @Value("${baton.claude-code.workspaces:/workspaces}") String workspaces,
                      @Value("${baton.claude-code.max-turns:8}") int maxTurns,
                      @Value("${baton.claude-code.max-turns-per-account:2}") int perAccount) {
        this.binary = binary;
        this.workspaces = Path.of(workspaces);
        this.total = new Semaphore(Math.max(1, maxTurns));
        this.perAccount = Math.max(1, perAccount);
        this.extensions = new Extensions(binary);
    }

    /** The account's plugins and skills, installed or updated: before a turn, and before Remote Control. */
    public List<String> prepare(Account account, Workspace workspace) throws IOException {
        var problems = new java.util.ArrayList<>(workspace.prepare(account));
        problems.addAll(extensions.apply(account, workspace));
        return problems;
    }

    /**
     * What the caller asks: the conversation it continues, the message, and the agent's own prompt.
     *
     * @param task whether it is a background task's run: then Claude Code gets the task's own
     *             tools to report progress and ask ({@link TaskTools})
     */
    public record Turn(String conversation, String message, String agentSystemPrompt, String caller,
                       Integer timeoutMinutes, boolean task) {

        /** With the account's own timeout. */
        public Turn(String conversation, String message, String agentSystemPrompt, String caller) {
            this(conversation, message, agentSystemPrompt, caller, null, false);
        }

        public Turn(String conversation, String message, String agentSystemPrompt, String caller,
                    Integer timeoutMinutes) {
            this(conversation, message, agentSystemPrompt, caller, timeoutMinutes, false);
        }
    }

    /** A turn of that conversation is already running, or the account or the service is at its limit. */
    public static class BusyException extends RuntimeException {
        public BusyException(String message) {
            super(message);
        }
    }

    private static final class Running {
        final Process process;
        volatile String stopped;
        /** A pause was asked for: stop at the next point where no tool is at work. */
        volatile boolean pausing;
        volatile boolean pauseScheduled;
        /** Tool calls made and not answered yet. */
        final java.util.concurrent.atomic.AtomicInteger working = new java.util.concurrent.atomic.AtomicInteger();

        Running(Process process) {
            this.process = process;
        }
    }

    private TaskTools taskTools;

    /** The task tools a background task's run gets; without them a task runs as a chat turn does. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTaskTools(TaskTools taskTools) {
        this.taskTools = taskTools;
    }

    /**
     * Runs the turn, passing every event to {@code events} as it comes, and answers the last one
     * (a {@link TurnEvent.Result} or a {@link TurnEvent.Failure}).
     *
     * @throws BusyException before anything runs, when it cannot start now
     */
    public TurnEvent run(Account account, Turn turn, Consumer<TurnEvent> events) {
        var workspace = new Workspace(workspaces, account.id());
        var session = workspace.session(account.id(), turn.conversation());
        var accountSlots = accounts.computeIfAbsent(account.id(), id -> new Semaphore(perAccount));
        if (running.containsKey(session)) {
            throw new BusyException("Claude Code is still working on the previous message of this "
                    + "conversation. Wait for it, or cancel it.");
        }
        if (!accountSlots.tryAcquire()) {
            throw new BusyException("Claude Code account '" + account.id() + "' is already running "
                    + perAccount + " turn(s). Try again when one finishes.");
        }
        if (!total.tryAcquire()) {
            accountSlots.release();
            throw new BusyException("baton-claude-code is running as many turns as it may. Try again shortly.");
        }
        var started = Instant.now();
        var tools = new LinkedHashSet<String>();
        TurnEvent last = null;
        try {
            for (var problem : prepare(account, workspace)) {
                events.accept(new TurnEvent.Text("⚠ " + problem + "\n\n"));
            }
            last = execute(account, turn, workspace, session, e -> {
                if (e instanceof TurnEvent.Tool tool) {
                    tools.add(tool.name());
                }
                events.accept(e);
            });
            return last;
        } catch (IOException e) {
            last = new TurnEvent.Failure("The workspace could not be prepared: " + e.getMessage());
            events.accept(last);
            return last;
        } finally {
            total.release();
            accountSlots.release();
            // Who, which account, how big, what it did and how it ended. Never the prompt or a token.
            log.info("Claude Code turn: account={} caller={} session={} promptChars={} tools={} took={}ms outcome={}",
                    account.id(), turn.caller(), session, turn.message() == null ? 0 : turn.message().length(),
                    tools, Duration.between(started, Instant.now()).toMillis(), outcome(last));
        }
    }

    private TurnEvent execute(Account account, Turn turn, Workspace workspace, UUID session,
                              Consumer<TurnEvent> events) throws IOException {
        var resume = workspace.started(session);
        var toolsKey = turn.task() && taskTools != null ? taskTools.open() : null;
        try {
            return execute(account, turn, workspace, session, resume, toolsKey, events);
        } finally {
            if (taskTools != null) {
                taskTools.close(toolsKey);
            }
        }
    }

    private TurnEvent execute(Account account, Turn turn, Workspace workspace, UUID session, boolean resume,
                              String toolsKey, Consumer<TurnEvent> events) throws IOException {
        var builder = new ProcessBuilder(ClaudeCodeCommand.arguments(binary, account, session, resume,
                turn.agentSystemPrompt(), toolsKey == null ? null : taskTools.mcpConfig(toolsKey)))
                .directory(workspace.work().toFile());
        builder.environment().clear();
        builder.environment().putAll(ClaudeCodeCommand.environment(account, workspace));

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            var failure = new TurnEvent.Failure("Claude Code could not be started ('" + binary + "'): " + e.getMessage());
            events.accept(failure);
            return failure;
        }
        var current = new Running(process);
        if (running.putIfAbsent(session, current) != null) {
            process.destroyForcibly();
            throw new BusyException("Claude Code is still working on the previous message of this conversation.");
        }
        var stderr = new StringBuilder();
        var stderrReader = Thread.ofVirtual().start(() -> drain(process, stderr));
        int minutes = turn.timeoutMinutes() != null ? turn.timeoutMinutes() : account.timeoutMinutes();
        var timeout = timers.schedule(() -> stop(current, "ran for more than " + minutes
                + " minutes and was stopped"), minutes, TimeUnit.MINUTES);
        TurnEvent end = null;
        try {
            try (var stdin = process.getOutputStream()) {
                stdin.write((turn.message() == null ? "" : turn.message()).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                // The process exited before reading its prompt; what it printed says why.
            }
            try (var out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = out.readLine()) != null) {
                    for (var event : StreamJsonEvents.parse(line)) {
                        if (event instanceof TurnEvent.Started) {
                            workspace.markStarted(session);
                        }
                        if (event instanceof TurnEvent.Tool) {
                            current.working.incrementAndGet();
                        }
                        if (event instanceof TurnEvent.Result) {
                            end = event;
                        }
                        events.accept(event);
                    }
                    var answered = StreamJsonEvents.toolResults(line);
                    if (answered > 0) {
                        current.working.addAndGet(-answered);
                    }
                    if (current.pausing && current.stopped == null && current.working.get() <= 0) {
                        pauseSoon(current);
                    }
                }
            }
            process.waitFor(GRACE.toSeconds(), TimeUnit.SECONDS);
            stderrReader.join(Duration.ofSeconds(2));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop(current, "was interrupted");
        } finally {
            timeout.cancel(false);
            running.remove(session, current);
            if (process.isAlive()) {
                kill(process, true);
            }
        }
        if (current.stopped != null) {
            end = new TurnEvent.Failure("Claude Code " + current.stopped + ".");
            events.accept(end);
            return end;
        }
        if (end == null) {
            var exit = process.isAlive() ? "still running" : "exit code " + process.exitValue();
            end = new TurnEvent.Failure("Claude Code ended without an answer (" + exit + ")"
                    + (stderr.isEmpty() ? "." : ": " + tail(stderr)));
            events.accept(end);
        }
        return end;
    }

    /**
     * Stops the running turn of a conversation, if there is one.
     *
     * @return whether one was running
     */
    public boolean cancel(String accountId, String conversation) {
        var session = new Workspace(workspaces, accountId).session(accountId, conversation);
        var current = running.get(session);
        if (current == null) {
            return false;
        }
        stop(current, "was cancelled");
        return true;
    }

    /**
     * Pauses the running turn of a conversation: it stops at the next point where no tool is at
     * work (a command half run, a file half written), or after {@code wait} at the latest. Claude
     * Code keeps the session as it was, so the next turn in that conversation resumes it with its
     * whole history.
     *
     * @return whether one was running
     */
    public boolean pause(String accountId, String conversation, Duration wait) {
        var session = new Workspace(workspaces, accountId).session(accountId, conversation);
        var current = running.get(session);
        if (current == null) {
            return false;
        }
        current.pausing = true;
        if (current.working.get() <= 0) {
            pauseSoon(current);
        } else {
            timers.schedule(() -> {
                if (current.stopped == null) {
                    stop(current, "was paused");
                }
            }, wait.toMillis(), TimeUnit.MILLISECONDS);
        }
        return true;
    }

    /**
     * Stops a run asked to pause, a moment after a tool's result came back: Claude Code writes the
     * result to its session after printing it, and a run stopped in between resumes thinking the
     * tool was cut short. Not if another tool started meanwhile: then the next result is awaited.
     */
    private void pauseSoon(Running current) {
        if (current.pauseScheduled) {
            return;
        }
        current.pauseScheduled = true;
        timers.schedule(() -> {
            current.pauseScheduled = false;
            if (current.stopped == null && current.working.get() <= 0) {
                stop(current, "was paused");
            }
        }, SAFE_POINT_GRACE.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void stop(Running current, String why) {
        current.stopped = why;
        kill(current.process, false);
        timers.schedule(() -> kill(current.process, true), GRACE.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * The whole tree: Claude Code runs commands of its own (a build, a test run), and one left alive
     * would keep the output open and the turn waiting for it.
     */
    private static void kill(Process process, boolean forcibly) {
        process.descendants().forEach(child -> {
            if (forcibly) {
                child.destroyForcibly();
            } else {
                child.destroy();
            }
        });
        if (forcibly) {
            process.destroyForcibly();
        } else {
            process.destroy();
        }
    }

    private static void drain(Process process, StringBuilder into) {
        try (var err = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = err.readLine()) != null) {
                synchronized (into) {
                    into.append(line).append('\n');
                    if (into.length() > STDERR_TAIL * 2) {
                        into.delete(0, into.length() - STDERR_TAIL);
                    }
                }
            }
        } catch (IOException ignored) {
            // The process is gone.
        }
    }

    private static String tail(StringBuilder stderr) {
        synchronized (stderr) {
            var s = stderr.toString().strip();
            return s.length() > STDERR_TAIL ? "…" + s.substring(s.length() - STDERR_TAIL) : s;
        }
    }

    private static String outcome(TurnEvent last) {
        if (last instanceof TurnEvent.Result r) {
            return r.error() ? "error" : "ok(" + r.numTurns() + " turns)";
        }
        if (last instanceof TurnEvent.Failure f) {
            return "failed: " + f.message();
        }
        return "unknown";
    }

    /** For the health check: whether the CLI answers. */
    public String version() {
        try {
            var process = new ProcessBuilder(binary, "--version").redirectErrorStream(true).start();
            process.getOutputStream().close();
            var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            return process.exitValue() == 0 ? out : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

}
