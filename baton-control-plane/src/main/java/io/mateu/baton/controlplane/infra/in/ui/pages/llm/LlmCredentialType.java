package io.mateu.baton.controlplane.infra.in.ui.pages.llm;

/** How a model is paid for, as the console offers the choice. */
public enum LlmCredentialType {
    /** A key stored here, encrypted. */
    API_KEY,
    /** Anthropic's workload identity federation: the agent's own platform token, no key. */
    WORKLOAD_IDENTITY
}
