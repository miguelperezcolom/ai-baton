package io.mateu.baton.controlplane.application.out.gitops.manifest;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;

import java.util.List;

/**
 * One Claude Code account as the repo declares it ({@code kind: claudecode}).
 *
 * <p>{@code tokenEnv} and {@code githubTokenEnv} name environment variables, never secrets, as
 * {@code credentialEnv} does for models and APIs. An absent or empty one leaves the stored secret
 * alone, so the owner can also paste the token in the console.
 */
public record ClaudeCodeAccountManifest(String id, String name, String owner, String description,
                                        Boolean enabled, String tokenEnv, String githubTokenEnv,
                                        List<String> repositories, String model,
                                        ClaudeCodePermissionMode permissionMode,
                                        List<String> allowedTools, List<String> disallowedTools,
                                        Integer maxTurns, Integer timeoutMinutes,
                                        String appendSystemPrompt, Boolean allowServiceCallers,
                                        Integer taskTimeoutMinutes, String notifyEmail, String notifyUrl,
                                        Boolean remoteControl, List<String> pluginMarketplaces,
                                        List<String> plugins, List<String> skills, String effort,
                                        Integer maxConcurrentTasks, List<String> notifyEvents,
                                        io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.GitHubAutopilot github) {
}
