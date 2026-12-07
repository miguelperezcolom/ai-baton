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
        return arguments(binary, account, session, resume, agentSystemPrompt, null);
    }

    /**
     * @param taskTools the {@code --mcp-config} of a background task's own tools ({@link TaskTools}),
     *                  or null for a chat turn: with it, the task's paragraph of system prompt and
     *                  those tools allowed without asking
     */
    public static List<String> arguments(String binary, Account account, UUID session, boolean resume,
                                         String agentSystemPrompt, String taskTools) {
        return arguments(binary, account, session, resume, agentSystemPrompt, taskTools, null, null);
    }

    /**
     * @param model  {@code --model} for this turn; null for the account's
     * @param effort {@code --effort} for this turn; null for the account's (and none when it has none)
     */
    public static List<String> arguments(String binary, Account account, UUID session, boolean resume,
                                         String agentSystemPrompt, String taskTools, String model,
                                         String effort) {
        var args = new ArrayList<String>();
        args.add(binary);
        args.add("-p");
        args.add("--output-format");
        args.add("stream-json");
        args.add("--verbose");
        args.add("--permission-mode");
        args.add(account.permissionMode() == null || account.permissionMode().isBlank()
                ? "acceptEdits" : account.permissionMode());
        var useModel = model != null && !model.isBlank() ? model : account.model();
        if (useModel != null && !useModel.isBlank()) {
            args.add("--model");
            args.add(useModel);
        }
        var useEffort = effort != null && !effort.isBlank() ? effort : account.effort();
        if (useEffort != null && !useEffort.isBlank()) {
            args.add("--effort");
            args.add(useEffort);
        }
        if (account.maxTurns() != null) {
            args.add("--max-turns");
            args.add(String.valueOf(account.maxTurns()));
        }
        if (taskTools != null) {
            args.add("--mcp-config");
            args.add(taskTools);
        }
        var system = systemPrompt(account.appendSystemPrompt(), agentSystemPrompt);
        if (taskTools != null) {
            system = system == null ? TaskTools.SYSTEM_PROMPT : system + "\n\n" + TaskTools.SYSTEM_PROMPT;
        }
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
        var allowed = new ArrayList<>(account.allowedTools());
        if (taskTools != null) {
            allowed.addAll(TaskTools.allowed());
        }
        if (!allowed.isEmpty()) {
            args.add("--allowedTools");
            args.addAll(allowed);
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
