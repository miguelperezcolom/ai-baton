package io.mateu.baton.controlplane.application.usecases.llm.update;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;

/**
 * Note what is not here: the API key. An LLM's credential is replaced through its own use case,
 * so an ordinary save cannot blank a working key just because the form rendered it empty — which
 * is exactly what a write-only field does when it is wired through the update path.
 *
 * <p>Workload identity is here because it is not a secret. Null means the API key.
 */
public record UpdateLlmCommand(String id, String name, LlmProvider provider, String model,
                               String baseUrl, Double temperature, Integer maxTokens,
                               boolean enabled, WorkloadIdentity workloadIdentity) {

    /** An entry paid for with its API key. */
    public UpdateLlmCommand(String id, String name, LlmProvider provider, String model,
                            String baseUrl, Double temperature, Integer maxTokens, boolean enabled) {
        this(id, name, provider, model, baseUrl, temperature, maxTokens, enabled, null);
    }
}
