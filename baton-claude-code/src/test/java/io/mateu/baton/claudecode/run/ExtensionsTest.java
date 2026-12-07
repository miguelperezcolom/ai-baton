package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtensionsTest {

    @TempDir
    Path dir;

    /** Writes each call to calls.log; "bad@m" fails to install. */
    private Path fakeClaude() throws Exception {
        var log = dir.resolve("calls.log");
        var file = dir.resolve("claude");
        Files.writeString(file, """
                #!/bin/sh
                echo "$*" >> %s
                case "$*" in *bad@m*) echo "Plugin bad@m not found"; exit 1;; esac
                echo ok
                """.formatted(log));
        file.toFile().setExecutable(true);
        return file;
    }

    private List<String> calls() throws Exception {
        var log = dir.resolve("calls.log");
        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    private Path skillsRepository() throws Exception {
        var repo = dir.resolve("team-skills");
        Files.createDirectories(repo.resolve("skills/review"));
        Files.createDirectories(repo.resolve("skills/deploy"));
        Files.writeString(repo.resolve("skills/review/SKILL.md"), "---\nname: review\n---\nReview.");
        Files.writeString(repo.resolve("skills/deploy/SKILL.md"), "---\nname: deploy\n---\nDeploy.");
        git(repo, "init", "-q", "-b", "main");
        git(repo, "add", ".");
        git(repo, "-c", "user.email=t@t", "-c", "user.name=t", "commit", "-q", "-m", "skills");
        return repo;
    }

    private static void git(Path in, String... args) throws Exception {
        var command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        var p = new ProcessBuilder(command).directory(in.toFile()).inheritIO().start();
        assertEquals(0, p.waitFor());
    }

    private static Account account(List<String> marketplaces, List<String> plugins, List<String> skills) {
        return new Account("anas", "Ana", "ana", List.of(), null, "acceptEdits", List.of(), List.of(), null, 1,
                null, false, "tok", null, 0, null, null, true, marketplaces, plugins, skills);
    }

    @Test
    void installs_once_uninstalls_what_left_the_list_and_links_skills() throws Exception {
        var extensions = new Extensions(fakeClaude().toString(), Duration.ofMinutes(10), Clock.systemUTC());
        var workspace = new Workspace(dir.resolve("ws"), "anas");
        var skills = skillsRepository().toUri().toString();
        workspace.prepare(account(List.of(), List.of(), List.of()));

        var problems = extensions.apply(account(List.of("anthropics/claude-plugins"),
                List.of("pr-review@claude-plugins", "bad@m"), List.of(skills)), workspace);
        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.getFirst().startsWith("Could not install the plugin bad@m"), problems.toString());
        assertEquals(List.of("plugin marketplace add anthropics/claude-plugins",
                "plugin install pr-review@claude-plugins --scope user",
                "plugin install bad@m --scope user"), calls());

        var linked = workspace.home().resolve(".claude/skills");
        assertTrue(Files.isSymbolicLink(linked.resolve("review")));
        assertTrue(Files.exists(linked.resolve("deploy/SKILL.md")));

        // A person's own skill of the same name is never replaced.
        Files.delete(linked.resolve("deploy"));
        Files.createDirectories(linked.resolve("deploy"));
        Files.writeString(linked.resolve("deploy/SKILL.md"), "mine");

        // Again: only what failed is tried again.
        Files.delete(dir.resolve("calls.log"));
        extensions.apply(account(List.of("anthropics/claude-plugins"),
                List.of("pr-review@claude-plugins", "bad@m"), List.of(skills)), workspace);
        assertEquals(List.of("plugin install bad@m --scope user"), calls());
        assertEquals("mine", Files.readString(linked.resolve("deploy/SKILL.md")));

        // Taken off the list: the plugin is uninstalled, the skills' links go, the person's own stays.
        Files.delete(dir.resolve("calls.log"));
        assertEquals(List.of(), extensions.apply(account(List.of("anthropics/claude-plugins"), List.of(), List.of()),
                workspace));
        assertEquals(List.of("plugin uninstall pr-review@claude-plugins --scope user"), calls());
        assertFalse(Files.exists(linked.resolve("review"), java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals("mine", Files.readString(linked.resolve("deploy/SKILL.md")));
        try (var clones = Files.list(Extensions.skillsRoot(workspace))) {
            assertEquals(0, clones.count());
        }
    }

    @Test
    void two_skill_repositories_with_the_same_name_do_not_meet() {
        var workspace = new Workspace(dir.resolve("ws"), "anas");
        var a = Extensions.skillDirectory(workspace, "https://github.com/acme/skills.git");
        var b = Extensions.skillDirectory(workspace, "https://github.com/other/skills.git");
        assertTrue(a.getFileName().toString().startsWith("skills-"), a.toString());
        assertFalse(a.equals(b));
    }

    @Test
    void state_is_kind_and_value_per_line() throws Exception {
        var state = dir.resolve("extensions");
        Files.writeString(state, "plugin a@m\nplugin b@m\nskills https://x/y.git\nnonsense\n");
        var read = Extensions.read(state);
        assertEquals(List.of("a@m", "b@m"), List.copyOf(read.get("plugin")));
        assertEquals(List.of("https://x/y.git"), List.copyOf(read.get("skills")));
        assertEquals(2, read.size());
    }
}
