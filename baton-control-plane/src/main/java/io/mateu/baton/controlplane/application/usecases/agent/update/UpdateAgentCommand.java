package io.mateu.baton.controlplane.application.usecases.agent.update;

import java.util.List;
import java.util.Map;

public record UpdateAgentCommand(String id, String name, String systemPrompt, String llmId,
                                 List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                                 String description,
                                 boolean enabled, Map<String, Object> outputSchema,
                                 String claudeCodeAccountId, Map<String, Object> state, Integer historyMessages) {

    public UpdateAgentCommand(String id, String name, String systemPrompt, String llmId,
                              List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                              String description, boolean enabled, Map<String, Object> outputSchema,
                              String claudeCodeAccountId) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, outputSchema,
                claudeCodeAccountId, null, null);
    }

    public UpdateAgentCommand(String id, String name, String systemPrompt, String llmId,
                              List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                              String description, boolean enabled, Map<String, Object> outputSchema) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, outputSchema, null, null, null);
    }

    public UpdateAgentCommand(String id, String name, String systemPrompt, String llmId,
                              List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                              String description, boolean enabled) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, null, null, null, null);
    }
}
