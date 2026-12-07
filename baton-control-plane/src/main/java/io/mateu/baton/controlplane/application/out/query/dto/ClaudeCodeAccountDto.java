package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;

import java.time.LocalDateTime;

/**
 * One Claude Code account as everything outside the domain reads it: whether each secret is set,
 * never the secret.
 */
public record ClaudeCodeAccountDto(String id, String name, String owner, String description,
                                   ClaudeCodeSettings settings, boolean tokenSet,
                                   boolean githubTokenSet, boolean enabled, LocalDateTime created) {
}
