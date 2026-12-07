package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * An account's directory, which persists like a person's own disk:
 *
 * <pre>
 * {workspaces}/{account}/home   HOME: git config, Claude Code's own session history (~/.claude)
 * {workspaces}/{account}/work   where Claude Code runs, and where the repositories are cloned
 * </pre>
 *
 * <p>No secret is ever written here. Git gets the GitHub token through {@code GIT_ASKPASS}, a script
 * that only prints the {@code GH_TOKEN} variable of the process that runs it.
 */
@Slf4j
public final class Workspace {

    private static final String ASKPASS = """
            #!/bin/sh
            # Written by baton-claude-code. Prints the token from the environment; holds none.
            case "$1" in
              Username*) echo "x-access-token" ;;
              *) echo "$GH_TOKEN" ;;
            esac
            """;

    private final Path root;
    private final Path home;
    private final Path work;

    public Workspace(Path workspaces, String accountId) {
        if (!accountId.matches("[A-Za-z0-9._-]+") || accountId.startsWith(".")) {
            throw new IllegalArgumentException("Claude Code account id '" + accountId
                    + "' cannot name a workspace (letters, digits, '.', '_' and '-' only)");
        }
        this.root = workspaces.resolve(accountId);
        this.home = root.resolve("home");
        this.work = root.resolve("work");
    }

    public Path home() {
        return home;
    }

    public Path work() {
        return work;
    }

    Path askpass() {
        return home.resolve(".baton").resolve("askpass.sh");
    }

    /**
     * Creates the directories and clones the account's repositories that are not there yet.
     *
     * @return one line per repository that could not be cloned: the turn still runs, with what is there
     */
    public List<String> prepare(Account account) throws IOException {
        Files.createDirectories(work);
        Files.createDirectories(home.resolve(".baton").resolve("sessions"));
        var askpass = askpass();
        if (!Files.exists(askpass)) {
            Files.writeString(askpass, ASKPASS, StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(askpass, PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException e) {
                askpass.toFile().setExecutable(true, true);
            }
        }
        var problems = new ArrayList<String>();
        for (var repository : account.repositories()) {
            var dir = work.resolve(directoryOf(repository));
            if (Files.exists(dir)) {
                continue;
            }
            var problem = clone(repository, dir, account);
            if (problem != null) {
                problems.add(problem);
            }
        }
        return problems;
    }

    /** {@code https://github.com/a/b.git} → {@code b}. */
    static String directoryOf(String repository) {
        var name = repository.replaceAll("/+$", "").replaceAll("\\.git$", "");
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf(':')) + 1);
        return name.isBlank() || name.startsWith(".") ? "repository" : name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    String clone(String repository, Path dir, Account account) {
        try {
            Files.createDirectories(dir.getParent());
            var process = new ProcessBuilder("git", "clone", "--quiet", "--", repository, dir.toString())
                    .directory(dir.getParent().toFile())
                    .redirectErrorStream(true);
            process.environment().clear();
            process.environment().putAll(gitEnvironment(account));
            var running = process.start();
            running.getOutputStream().close();
            var output = new String(running.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!running.waitFor(10, TimeUnit.MINUTES)) {
                running.destroyForcibly();
                return "Cloning " + repository + " took more than 10 minutes and was stopped";
            }
            if (running.exitValue() != 0) {
                log.warn("Could not clone {} for Claude Code account {}: {}", repository, account.id(), output.strip());
                return "Could not clone " + repository + ": " + output.strip();
            }
            log.info("Cloned {} into the workspace of Claude Code account {}", repository, account.id());
            return null;
        } catch (IOException e) {
            return "Could not clone " + repository + ": " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Cloning " + repository + " was interrupted";
        }
    }

    /** What git needs, and nothing else from this process's environment. */
    Map<String, String> gitEnvironment(Account account) {
        var env = new LinkedHashMap<String, String>();
        env.put("HOME", home.toString());
        env.put("PATH", System.getenv().getOrDefault("PATH", "/usr/local/bin:/usr/bin:/bin"));
        env.put("LANG", "C.UTF-8");
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_ASKPASS", askpass().toString());
        if (account.githubToken() != null && !account.githubToken().isBlank()) {
            env.put("GH_TOKEN", account.githubToken());
        }
        return env;
    }

    /**
     * The Claude Code session for a Baton conversation: the same id every time for the same
     * account and conversation, so the next turn resumes it.
     */
    public UUID session(String accountId, String conversation) {
        return UUID.nameUUIDFromBytes((accountId + "\n" + conversation).getBytes(StandardCharsets.UTF_8));
    }

    /** Whether Claude Code has already started that session (then it is resumed, not created). */
    public boolean started(UUID session) {
        return Files.exists(marker(session));
    }

    public void markStarted(UUID session) {
        try {
            Files.createDirectories(marker(session).getParent());
            Files.writeString(marker(session), "");
        } catch (IOException e) {
            log.warn("Could not record that session {} started: {}", session, e.getMessage());
        }
    }

    private Path marker(UUID session) {
        return home.resolve(".baton").resolve("sessions").resolve(session.toString());
    }
}
