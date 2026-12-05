package io.mateu.baton.controlplane.domain.aggregates.claudecode.vo;

/**
 * Claude Code's {@code --permission-mode}. Nobody is at the keyboard to approve a tool, so what is
 * not allowed by the mode or by {@code allowedTools} is refused, not asked about.
 */
public enum ClaudeCodePermissionMode {
    /** Only what {@code allowedTools} lists runs. */
    DEFAULT("default"),
    /** File edits are accepted; anything else needs {@code allowedTools}. The default. */
    ACCEPT_EDITS("acceptEdits"),
    /** Reads and plans, changes nothing. */
    PLAN("plan"),
    /** Every tool runs without asking. Only for a workspace whose container is the whole boundary. */
    BYPASS_PERMISSIONS("bypassPermissions");

    private final String cli;

    ClaudeCodePermissionMode(String cli) {
        this.cli = cli;
    }

    /** The value the CLI takes. */
    public String cli() {
        return cli;
    }
}
