package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;

/** No secrets: they change through {@link ReplaceClaudeCodeSecretUseCase}. */
public record UpdateClaudeCodeAccountCommand(String id, String name, String owner,
                                             String description, ClaudeCodeSettings settings,
                                             boolean enabled) {
}
