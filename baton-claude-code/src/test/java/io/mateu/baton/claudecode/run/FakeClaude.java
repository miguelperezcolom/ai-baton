package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A stand-in for the {@code claude} CLI: a shell script that answers in stream-json. */
public final class FakeClaude {

    private FakeClaude() {
    }

    /**
     * Echoes the prompt, whether it was resumed, the token it got, and whether anything of the
     * test JVM's environment leaked into its own.
     */
    public static Path answering(Path dir) throws IOException {
        return script(dir, "claude", """
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "9.9.9 (Claude Code)"; exit 0; fi
                prompt=$(cat)
                case "$*" in *--resume*) mode=resume;; *) mode=new;; esac
                if [ -n "$USER$JAVA_HOME$MAVEN_HOME" ]; then leak=yes; else leak=no; fi
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                echo '{"type":"assistant","message":{"content":[{"type":"text","text":"Working."},{"type":"tool_use","name":"Bash","input":{"command":"git status"}}]}}'
                echo "{\\"type\\":\\"result\\",\\"subtype\\":\\"success\\",\\"is_error\\":false,\\"result\\":\\"$mode prompt=$prompt token=$CLAUDE_CODE_OAUTH_TOKEN leak=$leak home=$HOME\\",\\"session_id\\":\\"s1\\",\\"num_turns\\":2,\\"duration_ms\\":5,\\"total_cost_usd\\":0.01,\\"usage\\":{\\"input_tokens\\":10,\\"output_tokens\\":5}}"
                """);
    }

    /** Starts, then works until it is stopped. */
    public static Path slow(Path dir) throws IOException {
        return script(dir, "claude-slow", """
                #!/bin/sh
                cat > /dev/null
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                sleep 30
                """);
    }

    /** Fails before saying anything. */
    public static Path failing(Path dir) throws IOException {
        return script(dir, "claude-failing", """
                #!/bin/sh
                cat > /dev/null
                echo "Invalid API key · Please run /login" >&2
                exit 1
                """);
    }

    private static Path script(Path dir, String name, String body) throws IOException {
        var file = dir.resolve(name);
        Files.writeString(file, body);
        file.toFile().setExecutable(true);
        return file;
    }

    public static Account account(String id, String owner) {
        return new Account(id, id, owner, List.of(), "opus", "acceptEdits", List.of("Read", "Bash(git:*)"),
                List.of(), null, 1, null, false, "sk-ant-oat-test", null);
    }
}
