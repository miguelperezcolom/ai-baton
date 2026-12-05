package io.mateu.baton.claudecode.run;

import io.mateu.baton.claudecode.account.Account;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The {@code claude} command line for one turn, and the environment it runs with.
 *
 * <p>The prompt is not on the command line: it goes to the process's standard input, so it is
 * neither limited by the argument size nor visible in a process listing.
 */
public final class ClaudeCodeCommand {

    private ClaudeCodeCommand() {
    }

    public static List<String> arguments(String binary, Account account, UUID session, boolean resume,
                                         String agentSystemPrompt) {
        var args = new ArrayList<String>();
        args.add(binary);
        args.add("-p");
        args.add("--output-format");
        args.add("stream-json");
        args.add("--verbose");
        args.add("--permission-mode");
        args.add(account.permissionMode() == null || account.permissionMode().isBlank()
                ? "acceptEdits" : account.permissionMode());
        if (account.model() != null && !account.model().isBlank()) {
            args.add("--model");
            args.add(account.model());
        }
        if (account.maxTurns() != null) {
            args.add("--max-turns");
            args.add(String.valueOf(account.maxTurns()));
        }
        var system = systemPrompt(account.appendSystemPrompt(), agentSystemPrompt);
        if (system != null) {
            args.add("--append-system-prompt");
            args.add(system);
        }
        args.add(resume ? "--resume" : "--session-id");
        args.add(session.toString());
        // Variadic: each tool its own argument (a pattern such as "Bash(git log:*)" has a space).
        // Last, so nothing that follows can be read as one more tool.
        if (!account.disallowedTools().isEmpty()) {
            args.add("--disallowedTools");
            args.addAll(account.disallowedTools());
        }
        if (!account.allowedTools().isEmpty()) {
            args.add("--allowedTools");
            args.addAll(account.allowedTools());
        }
        return args;
    }

    /**
     * Only what Claude Code and git need. Nothing of this service's own environment, which holds
     * the service token, gets through.
     */
    public static Map<String, String> environment(Account account, Workspace workspace) {
        var env = new LinkedHashMap<>(workspace.gitEnvironment(account));
        env.put("CLAUDE_CODE_OAUTH_TOKEN", account.token());
        env.put("DISABLE_AUTOUPDATER", "1");
        env.put("CI", "true");
        return env;
    }

    static String systemPrompt(String account, String agent) {
        var parts = new ArrayList<String>();
        if (agent != null && !agent.isBlank()) {
            parts.add(agent.strip());
        }
        if (account != null && !account.isBlank()) {
            parts.add(account.strip());
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }
}
