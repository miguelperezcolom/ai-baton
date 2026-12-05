package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;

public record CreateClaudeCodeAccountCommand(String id, String name, String owner,
                                             String description, ClaudeCodeSettings settings) {
}
