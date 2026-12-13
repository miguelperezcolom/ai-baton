package io.mateu.baton.controlplane.domain.aggregates.claudecode.vo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * How Claude Code runs for an account: none of it secret.
 *
 * @param repositories        git URLs cloned into the workspace the first time it is used
 * @param model               {@code --model} ({@code opus}, {@code sonnet}, a full model name); null for the CLI's default
 * @param permissionMode      what runs without asking; see {@link ClaudeCodePermissionMode}
 * @param allowedTools        {@code --allowedTools} entries, e.g. {@code Bash(git:*)}
 * @param disallowedTools     {@code --disallowedTools} entries
 * @param maxTurns            {@code --max-turns}; null for no limit
 * @param timeoutMinutes      a turn still running after this is stopped
 * @param appendSystemPrompt  {@code --append-system-prompt}; null for none
 * @param allowServiceCallers whether a caller that is not the owner but a Baton service (a flow's
 *                            account) may use it. Off unless the owner turns it on.
 * @param taskTimeoutMinutes  a background task still running after this is stopped: tasks are the
 *                            long jobs, so they get longer than a chat turn
 * @param notifyEmail         where to say that a background task ended; null for no email
 * @param notifyUrl           a webhook (Slack, ntfy, your own) told when a background task ends;
 *                            null for none
 * @param remoteControl       keep a Claude Code Remote Control session open for the owner to watch
 *                            and steer from claude.ai/code or the Claude app. Needs the owner to sign
 *                            in once ({@code /login} in the chat): the long-lived token cannot open one.
 * @param pluginMarketplaces  plugin marketplaces to add: {@code owner/repo}, a git URL or a
 *                            {@code marketplace.json} URL, optionally with {@code #ref}
 * @param plugins             plugins to install from them, as {@code name@marketplace}
 * @param skills              git repositories of skills: every directory in them that holds a
 *                            {@code SKILL.md} becomes one of the account's personal skills
 * @param effort              {@code --effort} ({@code low}, {@code medium}, {@code high}, {@code xhigh},
 *                            {@code max}); null for the CLI's default. A task may ask for another.
 * @param maxConcurrentTasks  how many background tasks run at once, each in a git worktree of its
 *                            own; the rest wait in order. At least 1; 0 means the default, 2.
 * @param notifyEvents        the task events the webhook ({@code notifyUrl}) is told: QUEUED, STARTED,
 *                            PROGRESS, NEEDS_INPUT, PAUSED, RESUMED, DONE, FAILED, CANCELLED,
 *                            INTERRUPTED. Empty: DONE, NEEDS_INPUT, FAILED and CANCELLED, as always.
 * @param github              the GitHub autopilot: the repositories it looks after, whose acts it
 *                            follows, and its models; off (no repositories) unless set
 */
public record ClaudeCodeSettings(List<String> repositories, String model,
                                 ClaudeCodePermissionMode permissionMode,
                                 List<String> allowedTools, List<String> disallowedTools,
                                 Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                                 boolean allowServiceCallers, int taskTimeoutMinutes, String notifyEmail,
                                 String notifyUrl, boolean remoteControl, List<String> pluginMarketplaces,
                                 List<String> plugins, List<String> skills, String effort,
                                 int maxConcurrentTasks, List<String> notifyEvents, GitHubAutopilot github) {

    public static final int DEFAULT_TIMEOUT_MINUTES = 30;
    public static final int DEFAULT_TASK_TIMEOUT_MINUTES = 240;
    public static final int DEFAULT_MAX_CONCURRENT_TASKS = 2;
    public static final int MAX_CONCURRENT_TASKS = 10;
    public static final List<String> EFFORTS = List.of("low", "medium", "high", "xhigh", "max");
    public static final List<String> TASK_EVENTS = List.of("QUEUED", "STARTED", "PROGRESS", "NEEDS_INPUT", "PAUSED",
            "RESUMED", "DONE", "FAILED", "CANCELLED", "INTERRUPTED");

    /** Without the GitHub autopilot: off. */
    public ClaudeCodeSettings(List<String> repositories, String model, ClaudeCodePermissionMode permissionMode,
                              List<String> allowedTools, List<String> disallowedTools, Integer maxTurns,
                              int timeoutMinutes, String appendSystemPrompt, boolean allowServiceCallers,
                              int taskTimeoutMinutes, String notifyEmail, String notifyUrl, boolean remoteControl,
                              List<String> pluginMarketplaces, List<String> plugins, List<String> skills,
                              String effort, int maxConcurrentTasks, List<String> notifyEvents) {
        this(repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns, timeoutMinutes,
                appendSystemPrompt, allowServiceCallers, taskTimeoutMinutes, notifyEmail, notifyUrl, remoteControl,
                pluginMarketplaces, plugins, skills, effort, maxConcurrentTasks, notifyEvents, null);
    }

    /** Without notifyEvents: the webhook is told what it always was. */
    public ClaudeCodeSettings(List<String> repositories, String model, ClaudeCodePermissionMode permissionMode,
                              List<String> allowedTools, List<String> disallowedTools, Integer maxTurns,
                              int timeoutMinutes, String appendSystemPrompt, boolean allowServiceCallers,
                              int taskTimeoutMinutes, String notifyEmail, String notifyUrl, boolean remoteControl,
                              List<String> pluginMarketplaces, List<String> plugins, List<String> skills,
                              String effort, int maxConcurrentTasks) {
        this(repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns, timeoutMinutes,
                appendSystemPrompt, allowServiceCallers, taskTimeoutMinutes, notifyEmail, notifyUrl, remoteControl,
                pluginMarketplaces, plugins, skills, effort, maxConcurrentTasks, null, null);
    }

    /** Without effort and task concurrency: none, and the default. */
    public ClaudeCodeSettings(List<String> repositories, String model, ClaudeCodePermissionMode permissionMode,
                              List<String> allowedTools, List<String> disallowedTools, Integer maxTurns,
                              int timeoutMinutes, String appendSystemPrompt, boolean allowServiceCallers,
                              int taskTimeoutMinutes, String notifyEmail, String notifyUrl, boolean remoteControl,
                              List<String> pluginMarketplaces, List<String> plugins, List<String> skills) {
        this(repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns, timeoutMinutes,
                appendSystemPrompt, allowServiceCallers, taskTimeoutMinutes, notifyEmail, notifyUrl, remoteControl,
                pluginMarketplaces, plugins, skills, null, 0, null, null);
    }

    /** Without Remote Control, plugins and skills. */
    public ClaudeCodeSettings(List<String> repositories, String model, ClaudeCodePermissionMode permissionMode,
                              List<String> allowedTools, List<String> disallowedTools, Integer maxTurns,
                              int timeoutMinutes, String appendSystemPrompt, boolean allowServiceCallers,
                              int taskTimeoutMinutes, String notifyEmail, String notifyUrl) {
        this(repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns, timeoutMinutes,
                appendSystemPrompt, allowServiceCallers, taskTimeoutMinutes, notifyEmail, notifyUrl, false,
                List.of(), List.of(), List.of());
    }

    /** Without background-task settings: their defaults. */
    public ClaudeCodeSettings(List<String> repositories, String model, ClaudeCodePermissionMode permissionMode,
                              List<String> allowedTools, List<String> disallowedTools, Integer maxTurns,
                              int timeoutMinutes, String appendSystemPrompt, boolean allowServiceCallers) {
        this(repositories, model, permissionMode, allowedTools, disallowedTools, maxTurns, timeoutMinutes,
                appendSystemPrompt, allowServiceCallers, DEFAULT_TASK_TIMEOUT_MINUTES, null, null);
    }

    /** What a new account starts with: edits accepted, the usual build and git commands allowed. */
    public static final List<String> DEFAULT_ALLOWED_TOOLS = List.of(
            "Read", "Edit", "Write", "Glob", "Grep", "TodoWrite",
            "Bash(git:*)", "Bash(gh:*)", "Bash(ls:*)", "Bash(cat:*)",
            "Bash(mvn:*)", "Bash(./mvnw:*)", "Bash(npm:*)", "Bash(npx:*)", "Bash(node:*)");

    public ClaudeCodeSettings {
        repositories = clean(repositories);
        model = blankToNull(model);
        permissionMode = permissionMode == null ? ClaudeCodePermissionMode.ACCEPT_EDITS : permissionMode;
        allowedTools = clean(allowedTools);
        disallowedTools = clean(disallowedTools);
        if (maxTurns != null && maxTurns < 1) {
            throw new IllegalArgumentException("Max turns must be at least 1, or empty for no limit");
        }
        if (timeoutMinutes <= 0) {
            timeoutMinutes = DEFAULT_TIMEOUT_MINUTES;
        }
        if (timeoutMinutes > 24 * 60) {
            throw new IllegalArgumentException("A turn cannot be given more than 24 hours");
        }
        appendSystemPrompt = blankToNull(appendSystemPrompt);
        if (taskTimeoutMinutes <= 0) {
            taskTimeoutMinutes = DEFAULT_TASK_TIMEOUT_MINUTES;
        }
        if (taskTimeoutMinutes > 24 * 60) {
            throw new IllegalArgumentException("A background task cannot be given more than 24 hours");
        }
        notifyEmail = blankToNull(notifyEmail);
        if (notifyEmail != null && !notifyEmail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new IllegalArgumentException("'" + notifyEmail + "' is not an email address");
        }
        notifyUrl = blankToNull(notifyUrl);
        if (notifyUrl != null && !notifyUrl.matches("https?://\\S+")) {
            throw new IllegalArgumentException("The notification webhook must be an http(s) URL");
        }
        for (var repository : repositories) {
            requireGitUrl(repository);
        }
        pluginMarketplaces = clean(pluginMarketplaces);
        for (var marketplace : pluginMarketplaces) {
            if (!marketplace.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(#\\S+)?|(https://|ssh://|git@)\\S+")) {
                throw new IllegalArgumentException("'" + marketplace + "' is not a plugin marketplace "
                        + "(owner/repo, a git URL or a marketplace.json URL)");
            }
        }
        plugins = clean(plugins);
        for (var plugin : plugins) {
            if (!plugin.matches("[A-Za-z0-9_.-]+(@[A-Za-z0-9_.-]+)?")) {
                throw new IllegalArgumentException("'" + plugin + "' is not a plugin (name@marketplace)");
            }
        }
        skills = clean(skills);
        for (var repository : skills) {
            requireGitUrl(repository);
        }
        effort = blankToNull(effort);
        if (effort != null) {
            effort = effort.toLowerCase(java.util.Locale.ROOT);
            if (!EFFORTS.contains(effort)) {
                throw new IllegalArgumentException("Effort must be one of " + String.join(", ", EFFORTS)
                        + ", or empty for Claude Code's default");
            }
        }
        if (maxConcurrentTasks <= 0) {
            maxConcurrentTasks = DEFAULT_MAX_CONCURRENT_TASKS;
        }
        if (maxConcurrentTasks > MAX_CONCURRENT_TASKS) {
            throw new IllegalArgumentException("At most " + MAX_CONCURRENT_TASKS + " background tasks can run at once");
        }
        notifyEvents = clean(notifyEvents == null ? null
                : notifyEvents.stream().map(e -> e == null ? null : e.trim().toUpperCase(java.util.Locale.ROOT)).toList());
        for (var event : notifyEvents) {
            if (!TASK_EVENTS.contains(event)) {
                throw new IllegalArgumentException("'" + event + "' is not a task event: " + String.join(", ", TASK_EVENTS));
            }
        }
        github = github == null ? GitHubAutopilot.off() : github;
    }

    public static ClaudeCodeSettings defaults() {
        return new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.ACCEPT_EDITS,
                DEFAULT_ALLOWED_TOOLS, List.of(), null, DEFAULT_TIMEOUT_MINUTES, null, false);
    }

    private static void requireGitUrl(String repository) {
        if (!repository.matches("(https://|ssh://|git@)\\S+")) {
            throw new IllegalArgumentException("'" + repository + "' is not a git URL "
                    + "(https://…, ssh://… or git@…)");
        }
    }

    private static List<String> clean(List<String> values) {
        if (values == null) {
            return List.of();
        }
        var out = new LinkedHashSet<String>();
        for (var v : values) {
            if (v != null && !v.isBlank()) {
                out.add(v.trim());
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
