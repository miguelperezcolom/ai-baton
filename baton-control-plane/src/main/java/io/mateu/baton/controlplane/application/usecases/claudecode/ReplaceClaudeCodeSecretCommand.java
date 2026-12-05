package io.mateu.baton.controlplane.application.usecases.claudecode;

/** {@code secret} null or blank clears it. */
public record ReplaceClaudeCodeSecretCommand(String id, Which which, String secret) {

    public enum Which {
        /** The OAuth token from {@code claude setup-token}. */
        TOKEN,
        /** The GitHub token used to clone and push. */
        GITHUB_TOKEN
    }
}
