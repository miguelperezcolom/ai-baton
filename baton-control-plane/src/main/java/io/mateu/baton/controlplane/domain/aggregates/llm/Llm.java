package io.mateu.baton.controlplane.domain.aggregates.llm;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.Credential;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmUsability;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.ModelName;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.SamplingOptions;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * A model this deployment may call, and the credential that pays for it.
 *
 * <p>The credential is the reason this aggregate is not a plain record. It arrives already
 * encrypted — see {@link Credential} — and it can only be <em>replaced</em>, never read back:
 * {@link #update} deliberately does not take one, so the ordinary edit path cannot blank a working
 * key by saving a form that rendered it as empty. That is not a hypothetical; it is the default
 * behaviour of every write-only field that is wired through an ordinary update.
 */
@NoArgsConstructor
@AllArgsConstructor
@Getter
public class Llm {

    LlmId id;
    Name name;
    LlmProvider provider;
    ModelName model;
    /** Null for a provider's own endpoint; set for OpenAI-compatible servers. */
    String baseUrl;
    SamplingOptions sampling;
    Credential credential;
    Enabled enabled;
    Time created;
    /**
     * Set when this model is paid for with Anthropic's workload identity federation instead of an
     * API key; null for the key. See {@link WorkloadIdentity}.
     */
    WorkloadIdentity workloadIdentity;

    public static Llm of(LlmId id, Name name, LlmProvider provider, ModelName model,
                         String baseUrl, SamplingOptions sampling) {
        var llm = new Llm();
        llm.id = id;
        llm.name = name;
        llm.provider = provider;
        llm.model = model;
        llm.baseUrl = baseUrl;
        llm.sampling = sampling != null ? sampling : SamplingOptions.defaults();
        // Catalogued before it is usable, on purpose: an entry can be written now and given a key
        // by someone who has one. `isUsable` is what keeps it out of an agent's config until then.
        llm.credential = Credential.none();
        llm.enabled = Enabled.yes();
        llm.created = new Time(LocalDateTime.now());
        return llm;
    }

    /** Everything about an LLM except its credential. */
    public void update(Name name, LlmProvider provider, ModelName model,
                       String baseUrl, SamplingOptions sampling, Enabled enabled) {
        this.name = name;
        this.provider = provider;
        this.model = model;
        this.baseUrl = baseUrl;
        this.sampling = sampling;
        this.enabled = enabled;
    }

    /**
     * Everything except the credential, including how the model is paid for. Unlike the key,
     * workload identity is not a secret — identifiers and a file path — so it travels with the
     * ordinary edit. Null switches the entry back to its API key, which is kept meanwhile.
     */
    public void update(Name name, LlmProvider provider, ModelName model,
                       String baseUrl, SamplingOptions sampling, Enabled enabled,
                       WorkloadIdentity workloadIdentity) {
        update(name, provider, model, baseUrl, sampling, enabled);
        this.workloadIdentity = workloadIdentity;
    }

    /** True when this model is paid for with workload identity rather than an API key. */
    public boolean usesWorkloadIdentity() {
        return workloadIdentity != null;
    }

    /**
     * Replaces the credential with an already-encrypted one. The only way it ever changes.
     */
    public void replaceCredential(Credential credential) {
        this.credential = credential;
    }

    /**
     * Why an agent may or may not be served this LLM.
     *
     * <p>The reason, not a boolean: the two callers that needed one used to derive it themselves
     * and both got it wrong for the same entry. See {@link LlmUsability}.
     */
    public LlmUsability usability() {
        return LlmUsability.of(enabled.value(), provider, credential.isSet(), workloadIdentity);
    }

    /** Whether an agent may be served this LLM. The reason is in {@link #usability()}. */
    public boolean isUsable() {
        return usability().isUsable();
    }
}
