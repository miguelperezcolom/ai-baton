package io.mateu.baton.controlplane.application.out.query.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record AgentDto(
        String id,
        String name,
        String systemPrompt,
        String llmId,
        List<String> mcpIds,
        List<String> ragIds,
        List<String> peerAgentIds,
        String description,
        boolean enabled,
        LocalDateTime created, Map<String, Object> outputSchema,
        /** Null for an agent that calls its model. */
        String claudeCodeAccountId,
        /** Its declared state; empty when it has none. */
        Map<String, Object> state,
        Integer historyMessages) {

    public AgentDto {
        state = state == null ? Map.of() : state;
    }

    public AgentDto(String id, String name, String systemPrompt, String llmId,
                    List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                    String description, boolean enabled, LocalDateTime created,
                    Map<String, Object> outputSchema, String claudeCodeAccountId) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, created,
                outputSchema, claudeCodeAccountId, Map.of(), null);
    }

    public AgentDto(String id, String name, String systemPrompt, String llmId,
                    List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                    String description, boolean enabled, LocalDateTime created,
                    Map<String, Object> outputSchema) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, created,
                outputSchema, null, Map.of(), null);
    }

    public AgentDto(String id, String name, String systemPrompt, String llmId,
                    List<String> mcpIds, List<String> ragIds, List<String> peerAgentIds,
                    String description, boolean enabled, LocalDateTime created) {
        this(id, name, systemPrompt, llmId, mcpIds, ragIds, peerAgentIds, description, enabled, created, null, null, Map.of(), null);
    }
}
