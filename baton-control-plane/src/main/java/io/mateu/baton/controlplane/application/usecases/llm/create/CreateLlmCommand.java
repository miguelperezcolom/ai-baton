package io.mateu.baton.controlplane.application.usecases.llm.create;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;

public record CreateLlmCommand(String id, String name, LlmProvider provider, String model,
                               String baseUrl, Double temperature, Integer maxTokens,
                               String apiKey, WorkloadIdentity workloadIdentity) {

    /** An entry paid for with its API key. */
    public CreateLlmCommand(String id, String name, LlmProvider provider, String model,
                            String baseUrl, Double temperature, Integer maxTokens, String apiKey) {
        this(id, name, provider, model, baseUrl, temperature, maxTokens, apiKey, null);
    }
}
