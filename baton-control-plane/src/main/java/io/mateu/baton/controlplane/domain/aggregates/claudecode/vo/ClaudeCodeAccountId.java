package io.mateu.baton.controlplane.domain.aggregates.claudecode.vo;

public record ClaudeCodeAccountId(String value) {
    public ClaudeCodeAccountId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A Claude Code account id is required");
        }
    }
    @Override public String toString() { return value; }
}
