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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * An account's directory, which persists like a person's own disk:
 *
 * <pre>
 * {workspaces}/{account}/home   HOME: git config, Claude Code's own session history (~/.claude)
 * {workspaces}/{account}/work   where Claude Code runs a chat turn, and where the repositories are cloned
 * {workspaces}/{account}/worktrees/{task}   where a background task runs: a git worktree of each
 *                                repository, on the task's own branch ({@link #prepareTask})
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
            // Tasks starting together would clone it twice.
            synchronized (REPO_LOCKS.computeIfAbsent(dir.toAbsolutePath().normalize(), p -> new Object())) {
                if (Files.exists(dir)) {
                    continue;
                }
                var problem = clone(repository, dir, account);
                if (problem != null) {
                    problems.add(problem);
                }
            }
        }
        return problems;
    }

    /** {@code https://github.com/a/b.git} → {@code b}. */
    public static String directoryOf(String repository) {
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

    // ---- a background task's own work tree --------------------------------------------------------

    /** Git operations on one repository, one at a time: two tasks starting together share its refs. */
    private static final Map<Path, Object> REPO_LOCKS = new ConcurrentHashMap<>();

    /** The branch a task works on, in every repository of the workspace. */
    public static String branchOf(String taskId) {
        return "baton/task-" + taskId;
    }

    /**
     * Where a background task runs: {@code {account}/worktrees/{task}}, with a git worktree of each
     * repository of the work tree, on the task's own branch. Its Claude Code session belongs to
     * this directory, so every run of the task uses it.
     */
    public Path taskTree(String taskId) {
        if (!taskId.matches("[A-Za-z0-9-]+")) {
            throw new IllegalArgumentException("Not a task id: " + taskId);
        }
        return root.resolve("worktrees").resolve(taskId);
    }

    /**
     * Makes the task's work tree: for each repository of the account cloned in the work tree and
     * not in the task's yet, a worktree on {@link #branchOf the task's branch}. A new branch starts
     * at the repository's default branch as the remote has it now (fetched first); without a remote
     * (or when it says no default branch), at the work tree's current commit. An existing branch
     * (the task ran before) is checked out as it is.
     *
     * @return one line per repository that the task works without, or that starts from less than
     *         the remote's latest
     */
    public List<String> prepareTask(Account account, String taskId) throws IOException {
        return prepareTask(account, taskId, null);
    }

    /** As {@link #prepareTask(Account, String)}, with only {@code only} (a repository's directory) when not null. */
    public List<String> prepareTask(Account account, String taskId, String only) throws IOException {
        var tree = taskTree(taskId);
        Files.createDirectories(tree);
        var problems = new ArrayList<String>();
        for (var repository : account.repositories()) {
            var name = directoryOf(repository);
            if (only != null && !only.equals(name)) {
                continue;
            }
            var main = work.resolve(name);
            var target = tree.resolve(name);
            if (!Files.exists(main.resolve(".git")) || Files.exists(target)) {
                continue;
            }
            synchronized (REPO_LOCKS.computeIfAbsent(main.toAbsolutePath().normalize(), p -> new Object())) {
                var problem = addWorktree(account, main, target, branchOf(taskId));
                if (problem != null) {
                    problems.add(problem);
                }
            }
        }
        return problems;
    }

    private String addWorktree(Account account, Path main, Path target, String branch) {
        var name = main.getFileName().toString();
        git(account, main, "worktree", "prune");
        if (git(account, main, "rev-parse", "--verify", "--quiet", "refs/heads/" + branch).ok()) {
            var add = git(account, main, "worktree", "add", "--quiet", target.toString(), branch);
            return add.ok() ? null : name + ": its branch " + branch + " could not be checked out: " + add.output();
        }
        String note = null;
        var base = defaultBranch(account, main);
        if (base == null) {
            if (!git(account, main, "rev-parse", "--verify", "--quiet", "HEAD^{commit}").ok()) {
                return name + " has no commit yet: this task works without it";
            }
            base = "HEAD";
            note = name + " has no remote default branch: the task's branch starts from the work tree's "
                    + "current commit";
        }
        var add = git(account, main, "worktree", "add", "--quiet", "--no-track", "-b", branch, target.toString(), base);
        if (!add.ok()) {
            return name + ": no worktree for this task (" + add.output() + "): it works without it";
        }
        log.info("Task worktree {} on branch {} from {} for Claude Code account {}", target, branch, base, account.id());
        return note;
    }

    /** {@code refs/remotes/origin/main}, fetched now; null when there is no remote or it names no default. */
    private String defaultBranch(Account account, Path main) {
        var remotes = git(account, main, "remote");
        if (!remotes.ok() || remotes.output().isBlank()) {
            return null;
        }
        var all = remotes.output().lines().map(String::strip).filter(r -> !r.isEmpty()).toList();
        var remote = all.contains("origin") ? "origin" : all.getFirst();
        var fetch = git(account, main, "fetch", "--quiet", "--prune", remote);
        if (!fetch.ok()) {
            log.warn("Could not fetch {} in {} for Claude Code account {}: {}", remote, main, account.id(),
                    fetch.output());
        }
        var head = git(account, main, "symbolic-ref", "--quiet", "refs/remotes/" + remote + "/HEAD");
        if (!head.ok()) {
            git(account, main, "remote", "set-head", remote, "--auto");
            head = git(account, main, "symbolic-ref", "--quiet", "refs/remotes/" + remote + "/HEAD");
        }
        if (!head.ok() || head.output().isBlank()) {
            return null;
        }
        var ref = head.output().strip();
        return git(account, main, "rev-parse", "--verify", "--quiet", ref + "^{commit}").ok() ? ref : null;
    }

    /**
     * Removes a task's work tree. Nothing done is lost silently: changes left uncommitted are
     * committed to the task's branch first, and a branch with commits on no other branch (local or
     * remote) is kept; one whose work is elsewhere already (pushed, merged) is deleted.
     *
     * @return what was kept, one line each; empty when nothing was
     */
    public List<String> removeTask(Account account, String taskId) throws IOException {
        var tree = taskTree(taskId);
        if (!Files.isDirectory(tree)) {
            return List.of();
        }
        var branch = branchOf(taskId);
        var kept = new ArrayList<String>();
        try (var dirs = Files.list(tree)) {
            for (var dir : dirs.toList()) {
                var main = work.resolve(dir.getFileName().toString());
                if (!Files.isRegularFile(dir.resolve(".git")) || !Files.exists(main.resolve(".git"))) {
                    continue;
                }
                synchronized (REPO_LOCKS.computeIfAbsent(main.toAbsolutePath().normalize(), p -> new Object())) {
                    var problem = removeWorktree(account, main, dir, branch, taskId);
                    if (problem != null) {
                        kept.add(problem);
                    }
                }
            }
        }
        if (kept.stream().noneMatch(k -> k.contains("worktree kept"))) {
            deleteTree(tree);
        }
        return kept;
    }

    private String removeWorktree(Account account, Path main, Path dir, String branch, String taskId) {
        var name = main.getFileName().toString();
        var status = git(account, dir, "status", "--porcelain");
        if (status.ok() && !status.output().isBlank()) {
            var add = git(account, dir, "add", "-A");
            var commit = add.ok() ? git(account, dir, "-c", "user.name=" + committer(account, dir, "user.name",
                            "Baton task " + taskId), "-c", "user.email=" + committer(account, dir, "user.email",
                            "baton@localhost"), "commit", "--quiet", "--no-verify", "-m",
                    "Baton task " + taskId + ": changes left uncommitted when the task was removed") : add;
            if (!commit.ok()) {
                return name + ": worktree kept at " + dir + ", its uncommitted changes could not be committed ("
                        + commit.output() + ")";
            }
        }
        var remove = git(account, main, "worktree", "remove", "--force", dir.toString());
        if (!remove.ok()) {
            return name + ": worktree kept at " + dir + " (" + remove.output() + ")";
        }
        var ref = "refs/heads/" + branch;
        if (!git(account, main, "rev-parse", "--verify", "--quiet", ref).ok()) {
            return null;
        }
        // --exclude takes the branch's name without refs/heads/ for --branches.
        var unique = git(account, main, "rev-list", "--count", ref, "--not", "--exclude=" + branch, "--branches",
                "--remotes");
        if (unique.ok() && unique.output().strip().equals("0")) {
            git(account, main, "branch", "-D", branch);
            return null;
        }
        var n = unique.ok() ? unique.output().strip() : "some";
        return name + ": branch " + branch + " kept, " + n + " commit(s) on no other branch";
    }

    /** The configured identity, or a stand-in: a commit must not fail for want of a name. */
    private String committer(Account account, Path dir, String key, String fallback) {
        var configured = git(account, dir, "config", "--get", key);
        return configured.ok() && !configured.output().isBlank() ? configured.output().strip() : fallback;
    }

    private static void deleteTree(Path tree) throws IOException {
        try (var paths = Files.walk(tree)) {
            for (var p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    record Git(boolean ok, String output) {
    }

    Git git(Account account, Path dir, String... args) {
        var command = new ArrayList<String>();
        command.add("git");
        command.addAll(List.of(args));
        try {
            var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
            builder.environment().clear();
            builder.environment().putAll(gitEnvironment(account));
            var process = builder.start();
            process.getOutputStream().close();
            var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                return new Git(false, "git " + args[0] + " took more than 5 minutes");
            }
            return new Git(process.exitValue() == 0, output.strip());
        } catch (IOException e) {
            return new Git(false, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Git(false, "interrupted");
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
