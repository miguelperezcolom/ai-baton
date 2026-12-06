package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * An account's plugins and skills, installed into its home the way a person would install them on
 * their own machine, so every turn, task and Remote Control session has them:
 *
 * <ul>
 *   <li>marketplaces: {@code claude plugin marketplace add <source>};</li>
 *   <li>plugins: {@code claude plugin install <name@marketplace> --scope user}; one taken off the
 *       list is uninstalled;</li>
 *   <li>skills: each repository is cloned under {@code ~/.baton/skills/<name>-<hash>}, and every directory in it
 *       that holds a {@code SKILL.md} is linked as {@code ~/.claude/skills/<name>}. The clones are
 *       pulled again at most every {@code refresh}.</li>
 * </ul>
 *
 * <p>What was applied is kept in {@code ~/.baton/extensions}: nothing runs again until the account's
 * lists change. A step that fails is reported (the turn still runs) and tried again next time.
 */
@Slf4j
public final class Extensions {

    private static final Duration COMMAND_TIMEOUT = Duration.ofMinutes(5);

    private final String binary;
    private final Duration refresh;
    private final Clock clock;

    public Extensions(String binary) {
        this(binary, Duration.ofMinutes(10), Clock.systemUTC());
    }

    Extensions(String binary, Duration refresh, Clock clock) {
        this.binary = binary;
        this.refresh = refresh;
        this.clock = clock;
    }

    /** @return one line per step that failed */
    public synchronized List<String> apply(Account account, Workspace workspace) throws IOException {
        var problems = new ArrayList<String>();
        var state = workspace.home().resolve(".baton").resolve("extensions");
        var applied = read(state);
        var env = environment(account, workspace);

        var marketplaces = new LinkedHashSet<>(applied.getOrDefault("marketplace", Set.of()));
        for (var source : account.pluginMarketplaces()) {
            if (marketplaces.contains(source)) {
                continue;
            }
            var r = claude(env, workspace, "plugin", "marketplace", "add", source);
            if (r.ok() || r.output().toLowerCase().contains("already")) {
                marketplaces.add(source);
            } else {
                problems.add("Could not add the plugin marketplace " + source + ": " + r.output());
            }
        }

        var plugins = new LinkedHashSet<>(applied.getOrDefault("plugin", Set.of()));
        for (var plugin : account.plugins()) {
            if (plugins.contains(plugin)) {
                continue;
            }
            var r = claude(env, workspace, "plugin", "install", plugin, "--scope", "user");
            if (r.ok() || r.output().toLowerCase().contains("already installed")) {
                plugins.add(plugin);
            } else {
                problems.add("Could not install the plugin " + plugin + ": " + r.output());
            }
        }
        for (var plugin : List.copyOf(plugins)) {
            if (!account.plugins().contains(plugin)) {
                var r = claude(env, workspace, "plugin", "uninstall", plugin, "--scope", "user");
                if (r.ok() || r.output().toLowerCase().contains("not installed")) {
                    plugins.remove(plugin);
                } else {
                    problems.add("Could not uninstall the plugin " + plugin + ": " + r.output());
                }
            }
        }

        var skills = new LinkedHashSet<String>();
        var pulled = applied.getOrDefault("pulled", Set.of()).stream().findFirst()
                .map(Instant::parse).orElse(Instant.EPOCH);
        var pullNow = pulled.plus(refresh).isBefore(clock.instant());
        for (var repository : account.skills()) {
            var dir = skillDirectory(workspace, repository);
            String problem = null;
            if (!Files.exists(dir)) {
                problem = workspace.clone(repository, dir, account);
            } else if (pullNow) {
                var r = Cli.run(List.of("git", "pull", "--quiet", "--ff-only"),
                        workspace.gitEnvironment(account), dir, COMMAND_TIMEOUT);
                if (!r.ok()) {
                    problem = "Could not update the skills of " + repository + ": " + r.output();
                }
            }
            if (problem != null) {
                problems.add(problem);
            }
            if (Files.exists(dir)) {
                skills.add(repository);
            }
        }
        link(workspace, account);
        forget(workspace, account);

        var next = new LinkedHashMap<String, Set<String>>();
        next.put("marketplace", marketplaces);
        next.put("plugin", plugins);
        next.put("skills", skills);
        next.put("pulled", Set.of((pullNow ? clock.instant() : pulled).toString()));
        write(state, next);
        if (!problems.isEmpty()) {
            log.warn("Claude Code account {}: {} plugin/skill step(s) failed", account.id(), problems.size());
        }
        return problems;
    }

    /** Every directory with a SKILL.md in the account's skill repositories, linked into ~/.claude/skills. */
    void link(Workspace workspace, Account account) throws IOException {
        var target = workspace.home().resolve(".claude").resolve("skills");
        Files.createDirectories(target);
        var root = skillsRoot(workspace);
        var wanted = new LinkedHashMap<String, Path>();
        for (var repository : account.skills()) {
            var dir = skillDirectory(workspace, repository);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> found = Files.find(dir, 3, (p, a) -> p.getFileName().toString().equals("SKILL.md")
                    && !p.toString().contains("/.git/"))) {
                for (var skill : found.map(Path::getParent).sorted().toList()) {
                    wanted.putIfAbsent(skill.getFileName().toString(), skill);
                }
            }
        }
        // Links of ours that are no longer wanted go; a person's own skill directories are left alone.
        try (Stream<Path> existing = Files.list(target)) {
            for (var link : existing.toList()) {
                if (!Files.isSymbolicLink(link)) {
                    continue;
                }
                var points = Files.readSymbolicLink(link);
                if (points.startsWith(root) && !points.equals(wanted.get(link.getFileName().toString()))) {
                    Files.delete(link);
                }
            }
        }
        for (var e : wanted.entrySet()) {
            var link = target.resolve(e.getKey());
            if (Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                // ours and right, or a person's own skill of that name: either way, left as it is
                continue;
            }
            Files.createSymbolicLink(link, e.getValue());
        }
    }

    /** Clones of skill repositories taken off the list go (only ours, under ~/.baton/skills). */
    private static void forget(Workspace workspace, Account account) throws IOException {
        var root = skillsRoot(workspace);
        if (!Files.isDirectory(root)) {
            return;
        }
        var wanted = account.skills().stream().map(r -> skillDirectory(workspace, r)).toList();
        try (Stream<Path> dirs = Files.list(root)) {
            for (var dir : dirs.toList()) {
                if (!wanted.contains(dir)) {
                    try (Stream<Path> all = Files.walk(dir)) {
                        for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                            Files.deleteIfExists(p);
                        }
                    }
                }
            }
        }
    }

    /** {@code ~/.baton/skills/<name>-<hash of the URL>}: two repositories called alike do not meet. */
    static Path skillDirectory(Workspace workspace, String repository) {
        var hash = java.util.HexFormat.of().formatHex(java.nio.ByteBuffer.allocate(4)
                .putInt(repository.strip().hashCode()).array());
        return skillsRoot(workspace).resolve(Workspace.directoryOf(repository) + "-" + hash);
    }

    static Path skillsRoot(Workspace workspace) {
        return workspace.home().resolve(".baton").resolve("skills");
    }

    private Cli.Result claude(Map<String, String> env, Workspace workspace, String... args) {
        var command = new ArrayList<String>();
        command.add(binary);
        command.addAll(List.of(args));
        var r = Cli.run(command, env, workspace.work(), COMMAND_TIMEOUT);
        log.info("Claude Code plugins: {} → exit {}", String.join(" ", args), r.exit());
        return r;
    }

    private static Map<String, String> environment(Account account, Workspace workspace) {
        var env = new LinkedHashMap<>(workspace.gitEnvironment(account));
        env.put("DISABLE_AUTOUPDATER", "1");
        env.put("CI", "true");
        return env;
    }

    /** {@code kind value} per line. */
    static Map<String, Set<String>> read(Path state) throws IOException {
        var out = new LinkedHashMap<String, Set<String>>();
        if (!Files.exists(state)) {
            return out;
        }
        for (var line : Files.readAllLines(state, StandardCharsets.UTF_8)) {
            var i = line.indexOf(' ');
            if (i > 0) {
                out.computeIfAbsent(line.substring(0, i), k -> new LinkedHashSet<>()).add(line.substring(i + 1));
            }
        }
        return out;
    }

    private static void write(Path state, Map<String, Set<String>> values) throws IOException {
        Files.createDirectories(state.getParent());
        var lines = new ArrayList<String>();
        values.forEach((k, vs) -> vs.forEach(v -> lines.add(k + " " + v)));
        var tmp = state.resolveSibling(state.getFileName() + ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        Files.move(tmp, state, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }
}
