package io.mateu.baton.agent.config;

import java.util.List;

/**
 * One agent's configuration, as the control plane resolved it.
 *
 * <p>The shape mirrors {@code ResolveAgentConfigUseCase.Resolved} on the other side. It is
 * restated here rather than shared through a jar on purpose: this is a wire contract between two
 * independently deployed services, and a shared class would make every field change a lockstep
 * release of both. Unknown fields are ignored on the way in, so the control plane can add one
 * without this service noticing.
 *
 * <p>{@code llm.apiKey} arrives in the clear. It is the reason the endpoint that serves this lives
 * under {@code /internal/**}, which only answers a caller presenting the
 * {@code X-Baton-Service-Token} service token.
 */
public record AgentConfig(
        String agentId,
        String agentName,
        String agentDescription,
        String systemPrompt,
        Llm llm,
        List<Mcp> mcps,
        List<Rag> rags,
        List<Peer> peers,
        Guardrails guardrails,
        List<String> warnings,
        ClaudeCode claudeCode,
        java.util.Map<String, Object> state,
        Integer historyMessages) {

    /** Stateless, with the runtime's history window. */
    public AgentConfig(String agentId, String agentName, String agentDescription, String systemPrompt,
                       Llm llm, List<Mcp> mcps, List<Rag> rags, List<Peer> peers, Guardrails guardrails,
                       List<String> warnings, ClaudeCode claudeCode) {
        this(agentId, agentName, agentDescription, systemPrompt, llm, mcps, rags, peers, guardrails, warnings,
                claudeCode, null, null);
    }

    /**
     * The declared state, read; empty for a stateless agent, a Claude Code one, or a declaration this
     * runtime cannot read (the control plane checked it, so that means a version mismatch, logged).
     */
    public io.mateu.baton.commons.state.StateDefinition stateDefinition() {
        if (state == null || state.isEmpty() || claudeCode != null) {
            return io.mateu.baton.commons.state.StateDefinition.empty();
        }
        try {
            return io.mateu.baton.commons.state.StateDefinition.parse(state);
        } catch (IllegalArgumentException e) {
            org.slf4j.LoggerFactory.getLogger(AgentConfig.class)
                    .warn("Agent {}: its state is not offered: {}", agentId, e.getMessage());
            return io.mateu.baton.commons.state.StateDefinition.empty();
        }
    }

    /** Without Claude Code: an agent that calls its model, as every agent was before. */
    public AgentConfig(String agentId, String agentName, String agentDescription, String systemPrompt,
                       Llm llm, List<Mcp> mcps, List<Rag> rags, List<Peer> peers, Guardrails guardrails,
                       List<String> warnings) {
        this(agentId, agentName, agentDescription, systemPrompt, llm, mcps, rags, peers, guardrails,
                warnings, null);
    }

    /**
     * Set when the agent is Claude Code: its turns go to {@code url} on baton-claude-code instead
     * of to a model, with the caller's own token. {@code llm} is then a stand-in (provider
     * {@code CLAUDE_CODE}, no key) that only names what usage is counted against.
     */
    public record ClaudeCode(String accountId, String accountName, String owner,
                             boolean allowServiceCallers, String url) {
    }

    /**
     * {@code workloadIdentity} is set when the model is paid for with Anthropic's workload identity
     * federation; then {@code apiKey} is null and the agent exchanges its own platform token.
     */
    public record Llm(String id, String name, String provider, String model, String baseUrl,
                      Double temperature, Integer maxTokens, String apiKey,
                      WorkloadIdentity workloadIdentity) {

        public Llm(String id, String name, String provider, String model, String baseUrl,
                   Double temperature, Integer maxTokens, String apiKey) {
            this(id, name, provider, model, baseUrl, temperature, maxTokens, apiKey, null);
        }

        public boolean usesWorkloadIdentity() {
            return workloadIdentity != null;
        }
    }

    /** Which Anthropic federation rule to exchange this agent's platform token against. */
    public record WorkloadIdentity(String organizationId, String federationRuleId,
                                   String serviceAccountId, String workspaceId,
                                   String identityTokenFile) {
    }

    /**
     * {@code callerToken}: FORWARD (default), EXCHANGE or NONE — what the server receives of the
     * caller's token (see CallerTokens); {@code tokenAudience}: who an exchanged one is for.
     */
    public record Mcp(String id, String name, String url, String transport, long timeoutSeconds,
                      String callerToken, String tokenAudience) {

        public Mcp(String id, String name, String url, String transport, long timeoutSeconds) {
            this(id, name, url, transport, timeoutSeconds, null, null);
        }
    }

    /** {@code description} becomes the tool description the model reads. See RagToolFactory. */
    public record Rag(String id, String name, String kind, String connectionUrl, String collection,
                      String embeddingModel, int topK, String description) {
    }

    /**
     * Another agent this one may call over A2A, at {@code a2aUrl}. {@code description} becomes the
     * tool description the model reads — see {@code PeerToolFactory}.
     */
    public record Peer(String id, String name, String description, String a2aUrl) {
    }

    /** A guardrail agent, called over A2A at {@code a2aUrl}. */
    public record Guardrail(String id, String name, String a2aUrl) {
    }

    /**
     * The guardrails of the route that picked this agent, in the order they run, and what a
     * guardrail that cannot give a verdict amounts to: {@code CLOSED} blocks, {@code OPEN} passes.
     */
    public record Guardrails(List<Guardrail> input, List<Guardrail> output, String failure) {
        public Guardrails {
            input = input == null ? List.of() : input;
            output = output == null ? List.of() : output;
        }

        public static Guardrails none() {
            return new Guardrails(List.of(), List.of(), "CLOSED");
        }

        public boolean failOpen() {
            return "OPEN".equalsIgnoreCase(failure);
        }
    }

    /** Null from /config and from a control plane that predates guardrails; none here. */
    public Guardrails guardrailsOrNone() {
        return guardrails == null ? Guardrails.none() : guardrails;
    }

    public List<String> mcpUrls() {
        return mcps == null ? List.of() : mcps.stream().map(Mcp::url).toList();
    }

    /** Null from a control plane that predates A2A; empty here. */
    public List<Peer> peersOrEmpty() {
        return peers == null ? List.of() : peers;
    }
}
