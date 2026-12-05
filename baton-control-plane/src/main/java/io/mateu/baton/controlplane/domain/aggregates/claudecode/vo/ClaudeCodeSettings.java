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
 */
public record ClaudeCodeSettings(List<String> repositories, String model,
                                 ClaudeCodePermissionMode permissionMode,
                                 List<String> allowedTools, List<String> disallowedTools,
                                 Integer maxTurns, int timeoutMinutes, String appendSystemPrompt,
                                 boolean allowServiceCallers, int taskTimeoutMinutes, String notifyEmail,
                                 String notifyUrl) {

    public static final int DEFAULT_TIMEOUT_MINUTES = 30;
    public static final int DEFAULT_TASK_TIMEOUT_MINUTES = 240;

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
            if (!repository.matches("(https://|ssh://|git@)\\S+")) {
                throw new IllegalArgumentException("'" + repository + "' is not a git URL "
                        + "(https://…, ssh://… or git@…)");
            }
        }
    }

    public static ClaudeCodeSettings defaults() {
        return new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.ACCEPT_EDITS,
                DEFAULT_ALLOWED_TOOLS, List.of(), null, DEFAULT_TIMEOUT_MINUTES, null, false);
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
