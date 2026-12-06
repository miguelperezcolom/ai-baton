package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.AccountClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Claude Code's Remote Control for an account: a {@code claude remote-control} process kept running
 * in the account's workspace, so its owner sees it in claude.ai/code and the Claude app (Code tab),
 * and can start and steer sessions there as if it were their own computer.
 *
 * <p><b>Signing in.</b> Remote Control does not take the long-lived token ({@code claude
 * setup-token}) the turns run with: it needs a claude.ai sign-in. {@link #login} starts
 * {@code claude auth login} in the account's home and answers the address to open; the owner signs
 * in there and passes the code it shows to {@link #finishLogin}. The sign-in is kept in the
 * account's home ({@code ~/.claude}), like on a person's own machine, until {@link #logout}.
 *
 * <p><b>Running.</b> {@link #start} runs it under a pseudo-terminal ({@code script}), answers its
 * first-run questions (turn Remote Control on, trust the work directory) and reads the session
 * address it prints. When it stops on its own it is started again, with growing pauses; one that
 * keeps failing at once is left stopped, with its last lines in {@link #status}. Whether it should
 * run is kept in the workspace, so a restart of this service brings it back. The account's
 * {@code remoteControl} setting must allow it; turning that off in the console stops it.
 */
@Component
@Slf4j
public class RemoteControl {

    private static final Pattern LOGIN_URL = Pattern.compile("https://\\S+/oauth/authorize\\S*");
    private static final Pattern SESSION_URL = Pattern.compile("https://claude\\.ai/code\\S*");
    private static final Pattern QUESTION = Pattern.compile("(?i)(enable remote control|trust)[^\\n]*(\\(y/n\\)|\\[y/n\\])\\s*$");
    private static final Pattern REFUSED = Pattern.compile("(?i)(doesn't look|invalid|error|failed|expired|denied)");
    private static final Duration LOGIN_WAIT = Duration.ofMinutes(10);
    private static final int TAIL = 4_000;
    private static final int GIVE_UP_AFTER = 6;

    private final String binary;
    private final Path workspaces;
    private final AccountClient accounts;
    private final TurnRunner runner;
    private final Map<String, Login> logins = new ConcurrentHashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "claude-code-remote-control");
        t.setDaemon(true);
        return t;
    });

    public RemoteControl(@Value("${baton.claude-code.binary:claude}") String binary,
                         @Value("${baton.claude-code.workspaces:/workspaces}") String workspaces,
                         AccountClient accounts, TurnRunner runner) {
        this.binary = binary;
        this.workspaces = Path.of(workspaces);
        this.accounts = accounts;
        this.runner = runner;
    }

    public enum State { OFF, STARTING, RUNNING, RESTARTING, FAILED }

    /** What the owner sees: signed in or not, and the session's state and address. */
    public record Status(boolean allowed, boolean signedIn, State state, String url, Instant since, String lastOutput) {
    }

    private record Login(Process process, StringBuilder output, Instant started) {
    }

    private static final class Session {
        final String accountId;
        volatile Process process;
        volatile State state = State.STARTING;
        volatile String url;
        volatile Instant since = Instant.now();
        volatile int failures;
        volatile boolean stopping;
        final StringBuilder output = new StringBuilder();

        Session(String accountId) {
            this.accountId = accountId;
        }
    }

    // ---- signing in ---------------------------------------------------------------------------

    /** Starts the claude.ai sign-in and answers the address to open. */
    public String login(Account account) throws IOException {
        var workspace = workspace(account);
        cancelLogin(account.id());
        var builder = new ProcessBuilder(binary, "auth", "login", "--claudeai")
                .directory(workspace.work().toFile()).redirectErrorStream(true);
        builder.environment().clear();
        builder.environment().putAll(environment(account, workspace));
        var process = builder.start();
        var output = new StringBuilder();
        Thread.ofVirtual().start(() -> pump(process.getInputStream(), output, null));
        var login = new Login(process, output, Instant.now());
        logins.put(account.id(), login);
        timers.schedule(() -> {
            if (logins.remove(account.id(), login)) {
                process.destroyForcibly();
            }
        }, LOGIN_WAIT.toSeconds(), TimeUnit.SECONDS);
        var deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            var m = LOGIN_URL.matcher(text(output));
            if (m.find()) {
                return m.group();
            }
            if (!process.isAlive()) {
                break;
            }
            sleep(200);
        }
        cancelLogin(account.id());
        throw new IllegalStateException("Claude Code did not offer a sign-in address: " + tail(text(output)));
    }

    /** Hands the code shown after signing in to the waiting {@code claude auth login}. */
    public String finishLogin(Account account, String code) throws IOException {
        var login = logins.remove(account.id());
        if (login == null || !login.process().isAlive()) {
            throw new IllegalStateException("No sign-in is waiting for a code: start one with /login.");
        }
        var before = text(login.output()).length();
        try (OutputStream in = login.process().getOutputStream()) {
            in.write((code.strip() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        // It ends when the code is good; when it is not, it says why and waits for another.
        var deadline = Instant.now().plusSeconds(90);
        while (login.process().isAlive() && Instant.now().isBefore(deadline)) {
            var after = text(login.output());
            var said = after.length() > before ? after.substring(before).strip() : "";
            if (!said.isEmpty() && REFUSED.matcher(said).find()) {
                login.process().destroyForcibly();
                throw new IllegalStateException("claude.ai did not accept the code: " + tail(said)
                        + " Start again with /login.");
            }
            sleep(250);
        }
        if (login.process().isAlive()) {
            login.process().destroyForcibly();
            throw new IllegalStateException("The sign-in did not finish. Start again with /login.");
        }
        if (!signedIn(account)) {
            var after = text(login.output());
            var said = after.length() > before ? after.substring(before).strip() : after;
            var reason = said.lines().filter(l -> !l.isBlank()).reduce((a, b) -> b).orElse("no reason given");
            throw new IllegalStateException("The sign-in failed: "
                    + reason.replaceFirst("^.*Paste code here if prompted >\\s*", "") + " Start again with /login.");
        }
        log.info("Claude Code account {} signed in to claude.ai for Remote Control", account.id());
        return "Signed in.";
    }

    public void logout(Account account) {
        stop(account.id());
        var workspace = workspace(account);
        var r = Cli.run(List.of(binary, "auth", "logout"), environment(account, workspace), workspace.home(),
                Duration.ofSeconds(30));
        log.info("Claude Code account {} signed out of claude.ai (exit {})", account.id(), r.exit());
    }

    private void cancelLogin(String accountId) {
        var old = logins.remove(accountId);
        if (old != null) {
            old.process().destroyForcibly();
        }
    }

    /** Signed in to claude.ai in the account's home (the long-lived token does not count). */
    public boolean signedIn(Account account) {
        var workspace = workspace(account);
        try {
            Files.createDirectories(workspace.home());
        } catch (IOException e) {
            return false;
        }
        var r = Cli.run(List.of(binary, "auth", "status"), environment(account, workspace), workspace.home(),
                Duration.ofSeconds(30));
        return r.output().matches("(?s).*\"loggedIn\"\\s*:\\s*true.*")
                && !r.output().matches("(?s).*\"authMethod\"\\s*:\\s*\"oauth_token\".*");
    }

    // ---- the session --------------------------------------------------------------------------

    public Status status(Account account) {
        var s = sessions.get(account.id());
        var signed = signedIn(account);
        if (s == null) {
            return new Status(account.remoteControl(), signed, State.OFF, null, null, null);
        }
        return new Status(account.remoteControl(), signed, s.state, s.url, s.since, tail(text(s.output)));
    }

    /** Starts it (or leaves the running one), and records that it should be running. */
    public synchronized Status start(Account account) throws IOException {
        if (!account.remoteControl()) {
            throw new IllegalStateException("Remote Control is off for this account: turn it on in the console "
                    + "(Claude Code accounts → Remote Control) first.");
        }
        if (!signedIn(account)) {
            throw new IllegalStateException("Remote Control needs a claude.ai sign-in: /login first.");
        }
        var workspace = workspace(account);
        Files.createDirectories(marker(workspace).getParent());
        Files.writeString(marker(workspace), "on\n");
        var s = sessions.get(account.id());
        if (s == null || s.state == State.FAILED || s.state == State.OFF) {
            s = new Session(account.id());
            sessions.put(account.id(), s);
            launch(account, s);
        }
        return status(account);
    }

    /** Stops it, and records that it should not run. */
    public synchronized void stop(String accountId) {
        try {
            Files.deleteIfExists(marker(new Workspace(workspaces, accountId)));
        } catch (IOException e) {
            log.warn("Could not record that Remote Control of {} is off: {}", accountId, e.getMessage());
        }
        var s = sessions.remove(accountId);
        if (s != null) {
            s.stopping = true;
            s.state = State.OFF;
            kill(s.process);
            log.info("Remote Control of Claude Code account {} stopped", accountId);
        }
    }

    private void launch(Account account, Session s) {
        Thread.ofVirtual().name("remote-control-" + account.id()).start(() -> {
            try {
                var workspace = workspace(account);
                for (var problem : runner.prepare(account, workspace)) {
                    append(s.output, "⚠ " + problem + "\n");
                }
                var builder = new ProcessBuilder(command(account)).directory(workspace.work().toFile())
                        .redirectErrorStream(true);
                builder.environment().clear();
                builder.environment().putAll(environment(account, workspace));
                builder.environment().put("TERM", "xterm-256color");
                builder.environment().put("COLUMNS", "200");
                builder.environment().put("LINES", "50");
                s.state = s.failures == 0 ? State.STARTING : State.RESTARTING;
                s.url = null;
                var started = Instant.now();
                var answered = new java.util.HashSet<String>();
                var process = builder.start();
                s.process = process;
                log.info("Remote Control of Claude Code account {} started", account.id());
                pump(process.getInputStream(), s.output, chunk -> {
                    var text = text(s.output);
                    var m = SESSION_URL.matcher(text);
                    String last = null;
                    while (m.find()) {
                        last = m.group();
                    }
                    if (last != null && !last.equals(s.url)) {
                        s.url = last;
                        s.state = State.RUNNING;
                        s.since = Instant.now();
                        s.failures = 0;
                    }
                    var lines = text.lines().toList();
                    var q = lines.isEmpty() ? null : QUESTION.matcher(lines.getLast());
                    if (q != null && q.find() && answered.add(q.group(1).toLowerCase())) {
                        // Each first-run question once per start: turn it on, trust the work directory.
                        answer(process, "y");
                    }
                });
                var exit = process.waitFor();
                if (s.stopping) {
                    return;
                }
                var ranFor = Duration.between(started, Instant.now());
                s.failures = ranFor.toMinutes() >= 2 ? 1 : s.failures + 1;
                if (s.failures >= GIVE_UP_AFTER) {
                    s.state = State.FAILED;
                    log.warn("Remote Control of Claude Code account {} keeps stopping (exit {}): left stopped",
                            account.id(), exit);
                    return;
                }
                s.state = State.RESTARTING;
                var pause = Math.min(600, 15L << Math.min(5, s.failures - 1));
                log.warn("Remote Control of Claude Code account {} stopped (exit {}); starting it again in {} s",
                        account.id(), exit, pause);
                timers.schedule(() -> relaunch(account.id(), s), pause, TimeUnit.SECONDS);
            } catch (Exception e) {
                s.state = State.FAILED;
                append(s.output, "\n" + e.getMessage());
                log.error("Remote Control of Claude Code account {} could not start", account.id(), e);
            }
        });
    }

    private void relaunch(String accountId, Session s) {
        if (s.stopping || sessions.get(accountId) != s) {
            return;
        }
        try {
            var account = accounts.get(accountId);
            if (!account.remoteControl()) {
                stop(accountId);
                return;
            }
            launch(account, s);
        } catch (RuntimeException e) {
            log.warn("Remote Control of {} not started again: {}", accountId, e.getMessage());
            timers.schedule(() -> relaunch(accountId, s), 60, TimeUnit.SECONDS);
        }
    }

    /** {@code script} gives it the terminal it expects; the command is one shell word list, quoted. */
    List<String> command(Account account) {
        var claude = new ArrayList<String>();
        claude.add(binary);
        claude.add("remote-control");
        claude.add("--name");
        claude.add(account.name() == null || account.name().isBlank() ? account.id() : account.name());
        claude.add("--permission-mode");
        claude.add(account.permissionMode() == null || account.permissionMode().isBlank()
                ? "acceptEdits" : account.permissionMode());
        var line = String.join(" ", claude.stream().map(RemoteControl::quote).toList());
        return List.of("script", "-qfec", line, "/dev/null");
    }

    static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** Back after a restart of this service: the accounts whose Remote Control was on. */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        if (!Files.isDirectory(workspaces)) {
            return;
        }
        try (var dirs = Files.list(workspaces)) {
            for (var dir : dirs.toList()) {
                var id = dir.getFileName().toString();
                if (!Files.exists(dir.resolve("home").resolve(".baton").resolve("remote-control"))) {
                    continue;
                }
                Thread.ofVirtual().start(() -> {
                    try {
                        start(accounts.get(id));
                    } catch (Exception e) {
                        log.warn("Remote Control of Claude Code account {} not resumed: {}", id, e.getMessage());
                    }
                });
            }
        } catch (IOException e) {
            log.warn("Could not look for Remote Control sessions to resume: {}", e.getMessage());
        }
        // An account whose owner turned Remote Control off in the console stops within minutes.
        timers.scheduleWithFixedDelay(this::follow, 5, 5, TimeUnit.MINUTES);
    }

    private void follow() {
        for (var id : List.copyOf(sessions.keySet())) {
            try {
                if (!accounts.get(id).remoteControl()) {
                    stop(id);
                }
            } catch (AccountClient.AccountUnavailableException e) {
                stop(id);
            } catch (RuntimeException e) {
                log.debug("Remote Control of {}: account not checked: {}", id, e.getMessage());
            }
        }
    }

    @PreDestroy
    void shutdown() {
        // Not stop(): that would record them as off, and a restart would not bring them back.
        sessions.values().forEach(s -> {
            s.stopping = true;
            kill(s.process);
        });
        logins.values().forEach(l -> l.process().destroyForcibly());
        timers.shutdownNow();
    }

    // ---- helpers ------------------------------------------------------------------------------

    private Workspace workspace(Account account) {
        return new Workspace(workspaces, account.id());
    }

    private static Path marker(Workspace workspace) {
        return workspace.home().resolve(".baton").resolve("remote-control");
    }

    /**
     * git's environment (HOME is the account's) and nothing else: in particular not the long-lived
     * token, which would take precedence over the claude.ai sign-in Remote Control needs.
     */
    private static Map<String, String> environment(Account account, Workspace workspace) {
        var env = new LinkedHashMap<>(workspace.gitEnvironment(account));
        env.put("DISABLE_AUTOUPDATER", "1");
        return env;
    }

    private static void pump(InputStream in, StringBuilder into, java.util.function.Consumer<String> each) {
        var buffer = new byte[4096];
        try (in) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                var chunk = new String(buffer, 0, n, StandardCharsets.UTF_8);
                append(into, chunk);
                if (each != null) {
                    each.accept(chunk);
                }
            }
        } catch (IOException ignored) {
            // the process is gone
        }
    }

    private static void append(StringBuilder into, String s) {
        synchronized (into) {
            into.append(s);
            if (into.length() > TAIL * 4) {
                into.delete(0, into.length() - TAIL * 2);
            }
        }
    }

    private static String text(StringBuilder b) {
        synchronized (b) {
            return Cli.strip(b.toString());
        }
    }

    private static String tail(String s) {
        return s.length() > TAIL ? "…" + s.substring(s.length() - TAIL) : s;
    }

    private static void answer(Process process, String what) {
        try {
            var in = process.getOutputStream();
            in.write((what + "\n").getBytes(StandardCharsets.UTF_8));
            in.flush();
        } catch (IOException ignored) {
            // it has gone already
        }
    }

    private static void kill(Process process) {
        if (process == null) {
            return;
        }
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
