package io.mateu.baton.controlplane.application.usecases.llm.create;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;

public record CreateLlmCommand(String id, String name, LlmProvider provider, String model,
                               String baseUrl, Double temperature, Integer maxTokens,
                               String apiKey) {
}
