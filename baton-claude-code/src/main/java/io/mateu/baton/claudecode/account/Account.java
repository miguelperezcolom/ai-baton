package io.mateu.baton.claudecode.account;

import java.util.List;

/**
 * One Claude Code account as the control plane resolves it ({@code ResolvedClaudeCodeAccount}),
 * restated here as a wire contract: unknown fields are ignored on the way in.
 *
 * <p>{@code token} and {@code githubToken} arrive in the clear; {@link #toString()} never prints them.
 */
public record Account(String id, String name, String owner, List<String> repositories, String model,
                      String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                      Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                      boolean allowServiceCallers, String token, String githubToken,
                      int taskTimeoutMinutes, String notifyEmail, String notifyUrl,
                      boolean remoteControl, List<String> pluginMarketplaces, List<String> plugins,
                      List<String> skills, String effort, int maxConcurrentTasks, List<String> notifyEvents,
                      GitHubAutopilot github) {

    /** How many of an account's background tasks run at once when it does not say. */
    public static final int DEFAULT_MAX_CONCURRENT_TASKS = 2;

    /** Without the GitHub autopilot: off. */
    public Account(String id, String name, String owner, List<String> repositories, String model,
                   String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                   Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                   boolean allowServiceCallers, String token, String githubToken,
                   int taskTimeoutMinutes, String notifyEmail, String notifyUrl,
                   boolean remoteControl, List<String> pluginMarketplaces, List<String> plugins,
                   List<String> skills, String effort, int maxConcurrentTasks, List<String> notifyEvents) {
        this(id, name, owner, repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns,
                timeoutMinutes, appendSystemPrompt, allowServiceCallers, token, githubToken, taskTimeoutMinutes,
                notifyEmail, notifyUrl, remoteControl, pluginMarketplaces, plugins, skills, effort, maxConcurrentTasks,
                notifyEvents, null);
    }

    /** Before {@code notifyEvents}: the webhook is told what it always was. */
    public Account(String id, String name, String owner, List<String> repositories, String model,
                   String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                   Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                   boolean allowServiceCallers, String token, String githubToken,
                   int taskTimeoutMinutes, String notifyEmail, String notifyUrl,
                   boolean remoteControl, List<String> pluginMarketplaces, List<String> plugins,
                   List<String> skills, String effort, int maxConcurrentTasks) {
        this(id, name, owner, repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns,
                timeoutMinutes, appendSystemPrompt, allowServiceCallers, token, githubToken, taskTimeoutMinutes,
                notifyEmail, notifyUrl, remoteControl, pluginMarketplaces, plugins, skills, effort, maxConcurrentTasks,
                null, null);
    }

    /**
     * Whether the account's webhook is told about events of this type: those it lists, or, when it
     * lists none, the ones it was always told (a task ended, or needs its owner).
     */
    public boolean notifies(String type) {
        return notifyEvents.isEmpty() ? java.util.Set.of("DONE", "NEEDS_INPUT", "FAILED", "CANCELLED").contains(type)
                : notifyEvents.contains(type);
    }

    /** Without per-account effort and task concurrency: their defaults. */
    public Account(String id, String name, String owner, List<String> repositories, String model,
                   String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                   Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                   boolean allowServiceCallers, String token, String githubToken,
                   int taskTimeoutMinutes, String notifyEmail, String notifyUrl,
                   boolean remoteControl, List<String> pluginMarketplaces, List<String> plugins,
                   List<String> skills) {
        this(id, name, owner, repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns,
                timeoutMinutes, appendSystemPrompt, allowServiceCallers, token, githubToken, taskTimeoutMinutes,
                notifyEmail, notifyUrl, remoteControl, pluginMarketplaces, plugins, skills, null, 0);
    }

    /** Without Remote Control, plugins and skills. */
    public Account(String id, String name, String owner, List<String> repositories, String model,
                   String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                   Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                   boolean allowServiceCallers, String token, String githubToken,
                   int taskTimeoutMinutes, String notifyEmail, String notifyUrl) {
        this(id, name, owner, repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns,
                timeoutMinutes, appendSystemPrompt, allowServiceCallers, token, githubToken, taskTimeoutMinutes,
                notifyEmail, notifyUrl, false, List.of(), List.of(), List.of(), null, 0);
    }

    /** Without background-task settings: their defaults. */
    public Account(String id, String name, String owner, List<String> repositories, String model,
                   String permissionMode, List<String> allowedTools, List<String> disallowedTools,
                   Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                   boolean allowServiceCallers, String token, String githubToken) {
        this(id, name, owner, repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns,
                timeoutMinutes, appendSystemPrompt, allowServiceCallers, token, githubToken, 0, null, null);
    }

    public Account {
        repositories = repositories == null ? List.of() : List.copyOf(repositories);
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        disallowedTools = disallowedTools == null ? List.of() : List.copyOf(disallowedTools);
        pluginMarketplaces = pluginMarketplaces == null ? List.of() : List.copyOf(pluginMarketplaces);
        plugins = plugins == null ? List.of() : List.copyOf(plugins);
        skills = skills == null ? List.of() : List.copyOf(skills);
        notifyEvents = notifyEvents == null ? List.of() : List.copyOf(notifyEvents);
        github = github == null ? GitHubAutopilot.OFF : github;
        if (timeoutMinutes <= 0) {
            timeoutMinutes = 30;
        }
        if (taskTimeoutMinutes <= 0) {
            taskTimeoutMinutes = 240;
        }
        if (maxConcurrentTasks <= 0) {
            maxConcurrentTasks = DEFAULT_MAX_CONCURRENT_TASKS;
        }
    }

    /**
     * The owner (by username or subject), or a Baton service when the owner allowed it. The same
     * rule the control plane applies at resolution, applied again here because this is where the
     * subscription is actually spent.
     */
    public boolean mayBeUsedBy(String username, String subject, boolean service) {
        return owner.equals(username) || owner.equals(subject) || (service && allowServiceCallers);
    }

    @Override
    public String toString() {
        return "Account[" + id + ", owner=" + owner + "]";
    }
}
