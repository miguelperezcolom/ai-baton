package io.mateu.baton.controlplane.domain.aggregates.claudecode.vo;

/**
 * A Claude Code account's secret (its OAuth token, or the GitHub token it pushes with), as the
 * domain is allowed to hold it: encrypted, and nothing else.
 *
 * <p>The same shape as an LLM's Credential and an API's ApiCredential, and a separate type for the
 * same reason they are separate from each other: a person's subscription token must not become
 * interchangeable with a model key by accident. {@link #toString()} stays overridden so Lombok's
 * toString on the aggregate cannot print it.
 */
public record ClaudeCodeSecret(String cipherText) {

    public static ClaudeCodeSecret none() { return new ClaudeCodeSecret(null); }

    public boolean isSet() { return cipherText != null && !cipherText.isBlank(); }

    @Override
    public String toString() { return isSet() ? "ClaudeCodeSecret[set]" : "ClaudeCodeSecret[unset]"; }
}
