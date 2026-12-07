package io.mateu.baton.controlplane.application.out.gitops.manifest;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;

/**
 * One LLM entry as the repo declares it. The field that is conspicuously absent is the API key:
 * a repo, public or not, is the wrong place for a credential. Instead {@code credentialEnv} names
 * an environment variable, and the control plane resolves it from its own Secret at sync time — so
 * the repo says <em>which</em> secret, and only the deployment holds the secret itself.
 */
public record LlmManifest(String id, String name, LlmProvider provider, String model,
                          String baseUrl, Double temperature, Integer maxTokens,
                          String credentialEnv, Boolean enabled,
                          WorkloadIdentity workloadIdentity) {

    public LlmManifest(String id, String name, LlmProvider provider, String model, String baseUrl,
                       Double temperature, Integer maxTokens, String credentialEnv, Boolean enabled) {
        this(id, name, provider, model, baseUrl, temperature, maxTokens, credentialEnv, enabled, null);
    }
}
