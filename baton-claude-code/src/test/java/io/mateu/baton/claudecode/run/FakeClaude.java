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

    /**
     * Says where it runs and how it was called: {@code cwd=<dir> args=<arguments>}, after waiting
     * for {@code $HOME/go} when the prompt is {@code wait} (so a test sees it running).
     */
    public static Path where(Path dir) throws IOException {
        return script(dir, "claude-where", """
                #!/bin/sh
                prompt=$(cat)
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                if [ "$prompt" = "wait" ]; then
                  i=0; while [ ! -f "$HOME/go" ] && [ $i -lt 300 ]; do sleep 0.1; i=$((i+1)); done
                fi
                printf '{"type":"result","subtype":"success","is_error":false,"result":"cwd=%s args=%s","session_id":"s1","num_turns":1,"duration_ms":5,"usage":{"input_tokens":1,"output_tokens":1}}\\n' "$(pwd -P)" "$*"
                """);
    }

    /** Answers at once, but leaves a process behind that keeps its output open for 30 s. */
    public static Path leavingAChild(Path dir) throws IOException {
        return script(dir, "claude-child", """
                #!/bin/sh
                cat > /dev/null
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                sleep 30 &
                echo '{"type":"result","subtype":"success","is_error":false,"result":"done","session_id":"s1","num_turns":1,"duration_ms":5,"usage":{"input_tokens":1,"output_tokens":1}}'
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

    /**
     * A task that plans: reports progress 0/3, uses a tool, reports 2/3 and ends with the answer
     * it was given as a prompt (so a test chooses whether it ends on a question). Says whether it
     * was resumed and whether it got the task tools (--mcp-config) in the answer's first word.
     */
    public static Path planning(Path dir) throws IOException {
        return script(dir, "claude-planning", planningScript());
    }

    public static String planningScript() {
        return """
                #!/bin/sh
                prompt=$(cat)
                case "$*" in *--resume*) mode=resume;; *) mode=new;; esac
                case "$*" in *--mcp-config*mcp__baton__report_progress*) tools=tools;; *) tools=notools;; esac
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                echo '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"p1","name":"mcp__baton__report_progress","input":{"done":0,"total":3,"step":"Reading the code","steps":["Read the code","Fix the test","Check"]}}]}}'
                echo '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"p1","content":"ok"}]}}'
                echo '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"b1","name":"Bash","input":{"command":"mvn test"}}]}}'
                echo '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"b1","content":"ok"}]}}'
                echo '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"p2","name":"mcp__baton__report_progress","input":{"done":2,"total":3,"step":"Fixing the test"}}]}}'
                echo '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"p2","content":"ok"}]}}'
                printf '{"type":"result","subtype":"success","is_error":false,"result":"%s %s %s","session_id":"s1","num_turns":3,"duration_ms":5,"total_cost_usd":0.02,"usage":{"input_tokens":10,"output_tokens":5}}\n' "$mode" "$tools" "$prompt"
                """;
    }

    /**
     * Starts a tool that takes a second (it writes {@code tool-finished} in HOME when it is done),
     * answers it, then works on until it is stopped: a pause asked for during the tool must let it
     * finish.
     */
    public static Path working(Path dir) throws IOException {
        return script(dir, "claude-working", """
                #!/bin/sh
                cat > /dev/null
                echo '{"type":"system","subtype":"init","session_id":"s1","model":"m"}'
                echo '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"b1","name":"Bash","input":{"command":"sleep 1"}}]}}'
                sleep 1
                touch "$HOME/tool-finished"
                echo '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"b1","content":"ok"}]}}'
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

    /** With repositories, an effort and a number of tasks that may run at once. */
    public static Account account(String id, String owner, List<String> repositories, String effort,
                                  int maxConcurrentTasks) {
        return new Account(id, id, owner, repositories, "opus", "acceptEdits", List.of("Read", "Bash(git:*)"),
                List.of(), null, 1, null, false, "sk-ant-oat-test", null, 0, null, null, false, List.of(),
                List.of(), List.of(), effort, maxConcurrentTasks);
    }
}
