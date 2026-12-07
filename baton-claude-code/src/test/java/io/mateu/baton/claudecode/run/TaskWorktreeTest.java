package io.mateu.baton.claudecode.run;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A background task's own work tree: a git worktree per repository, on its own branch. */
class TaskWorktreeTest {

    @TempDir
    Path tmp;

    /** A "remote": a bare repository whose default branch is main, with one commit. */
    Path remote() throws Exception {
        var seed = tmp.resolve("seed");
        Files.createDirectories(seed);
        git(seed, "init", "--quiet", "-b", "main");
        Files.writeString(seed.resolve("README.md"), "one\n");
        git(seed, "add", "README.md");
        git(seed, "commit", "--quiet", "-m", "one");
        var bare = tmp.resolve("app.git");
        git(tmp, "clone", "--quiet", "--bare", seed.toString(), bare.toString());
        return bare;
    }

    void pushToRemote(Path seedChange) throws Exception {
        var seed = tmp.resolve("seed");
        Files.writeString(seed.resolve("README.md"), Files.readString(seedChange));
        git(seed, "commit", "--quiet", "-am", "two");
        git(seed, "push", "--quiet", tmp.resolve("app.git").toString(), "main");
    }

    @Test
    void a_task_gets_a_worktree_on_its_own_branch_from_the_remotes_latest_default_branch() throws Exception {
        var bare = remote();
        var account = FakeClaude.account("anas", "ana", List.of(bare.toString()), null, 2);
        var workspace = new Workspace(tmp.resolve("ws"), "anas");
        assertThat(workspace.prepare(account)).isEmpty();
        // The remote moves on after the work tree was cloned: the task starts from where it is now.
        var change = tmp.resolve("change");
        Files.writeString(change, "two\n");
        pushToRemote(change);

        assertThat(workspace.prepareTask(account, "t1")).isEmpty();

        var tree = workspace.taskTree("t1").resolve("app");
        assertThat(tree).isEqualTo(tmp.resolve("ws/anas/worktrees/t1/app"));
        assertThat(Files.readString(tree.resolve("README.md"))).isEqualTo("two\n");
        assertThat(out(tree, "rev-parse", "--abbrev-ref", "HEAD")).isEqualTo("baton/task-t1");
        // The account's own work tree is left as it was.
        assertThat(Files.readString(workspace.work().resolve("app/README.md"))).isEqualTo("one\n");
        assertThat(out(workspace.work().resolve("app"), "rev-parse", "--abbrev-ref", "HEAD")).isEqualTo("main");

        // Two tasks at once, each on its own branch.
        assertThat(workspace.prepareTask(account, "t2")).isEmpty();
        assertThat(out(workspace.taskTree("t2").resolve("app"), "rev-parse", "--abbrev-ref", "HEAD"))
                .isEqualTo("baton/task-t2");

        // Ready already: a second run changes nothing.
        Files.writeString(tree.resolve("work.txt"), "half done\n");
        assertThat(workspace.prepareTask(account, "t1")).isEmpty();
        assertThat(tree.resolve("work.txt")).exists();
    }

    @Test
    void removing_a_task_keeps_a_branch_with_work_on_it_and_deletes_one_without() throws Exception {
        var bare = remote();
        var account = FakeClaude.account("anas", "ana", List.of(bare.toString()), null, 2);
        var workspace = new Workspace(tmp.resolve("ws"), "anas");
        workspace.prepare(account);
        workspace.prepareTask(account, "kept");
        workspace.prepareTask(account, "empty");
        // Left uncommitted: committed to the branch when the task is removed, never thrown away.
        Files.writeString(workspace.taskTree("kept").resolve("app/fix.txt"), "the fix\n");

        var kept = workspace.removeTask(account, "kept");
        var nothing = workspace.removeTask(account, "empty");

        var main = workspace.work().resolve("app");
        assertThat(kept).singleElement().asString().contains("branch baton/task-kept kept, 1 commit(s)");
        assertThat(workspace.taskTree("kept")).doesNotExist();
        assertThat(out(main, "show", "baton/task-kept:fix.txt")).isEqualTo("the fix");
        assertThat(nothing).isEmpty();
        assertThat(workspace.taskTree("empty")).doesNotExist();
        assertThat(out(main, "branch", "--list", "baton/task-empty")).isEmpty();
        assertThat(out(main, "worktree", "list")).doesNotContain("worktrees");

        // A task that ran again after its worktree was gone goes on from its branch.
        assertThat(workspace.prepareTask(account, "kept")).isEmpty();
        assertThat(workspace.taskTree("kept").resolve("app/fix.txt")).hasContent("the fix\n");
    }

    @Test
    void a_repository_without_a_remote_starts_the_branch_from_its_current_commit() throws Exception {
        var account = FakeClaude.account("anas", "ana", List.of("https://example.invalid/local.git"), null, 2);
        var workspace = new Workspace(tmp.resolve("ws"), "anas");
        // There already, so it is not cloned: a repository of its own, no remote.
        var local = workspace.work().resolve("local");
        Files.createDirectories(local);
        git(local, "init", "--quiet", "-b", "main");
        Files.writeString(local.resolve("a.txt"), "a\n");
        git(local, "add", "a.txt");
        git(local, "commit", "--quiet", "-m", "a");

        var problems = workspace.prepareTask(account, "t1");

        assertThat(problems).singleElement().asString().contains("no remote default branch");
        assertThat(workspace.taskTree("t1").resolve("local/a.txt")).hasContent("a\n");
    }

    @Test
    void an_empty_repository_is_left_out_and_said() throws Exception {
        var account = FakeClaude.account("anas", "ana", List.of("https://example.invalid/empty.git"), null, 2);
        var workspace = new Workspace(tmp.resolve("ws"), "anas");
        var empty = workspace.work().resolve("empty");
        Files.createDirectories(empty);
        git(empty, "init", "--quiet");

        assertThat(workspace.prepareTask(account, "t1")).singleElement().asString().contains("has no commit yet");
        assertThat(workspace.taskTree("t1")).isEmptyDirectory();
        assertThat(workspace.removeTask(account, "t1")).isEmpty();
        assertThat(workspace.taskTree("t1")).doesNotExist();
    }

    static String out(Path dir, String... args) throws Exception {
        return git(dir, args).strip();
    }

    static String git(Path dir, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-c", "user.name=Test", "-c", "user.email=t@t",
                "-c", "init.defaultBranch=main"));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new AssertionError("git " + String.join(" ", args) + " failed: " + output);
        }
        return output;
    }
}
