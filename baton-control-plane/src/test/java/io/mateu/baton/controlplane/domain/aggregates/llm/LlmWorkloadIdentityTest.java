package io.mateu.baton.controlplane.domain.aggregates.llm;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmUsability;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.ModelName;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** An Anthropic model paid for with the agent's platform identity instead of a key. */
class LlmWorkloadIdentityTest {

    static final WorkloadIdentity WIF = new WorkloadIdentity("org-1", "fdrl_1", null, null, null);

    Llm llm(LlmProvider provider, WorkloadIdentity wif) {
        var llm = Llm.of(new LlmId("m"), new Name("m"), provider, new ModelName("claude-haiku-5-5"), null, null);
        llm.update(llm.getName(), provider, llm.getModel(), null, llm.getSampling(), Enabled.yes(), wif);
        return llm;
    }

    @Test
    void needs_no_key() {
        var llm = llm(LlmProvider.ANTHROPIC, WIF);
        assertThat(llm.getCredential().isSet()).isFalse();
        assertThat(llm.usability()).isEqualTo(LlmUsability.USABLE);
    }

    @Test
    void needs_the_organization_and_the_rule() {
        assertThat(llm(LlmProvider.ANTHROPIC, new WorkloadIdentity("org-1", " ", null, null, null)).usability())
                .isEqualTo(LlmUsability.WORKLOAD_IDENTITY_INCOMPLETE);
        assertThat(llm(LlmProvider.ANTHROPIC, new WorkloadIdentity(null, "fdrl_1", null, null, null)).usability())
                .isEqualTo(LlmUsability.WORKLOAD_IDENTITY_INCOMPLETE);
    }

    @Test
    void is_anthropic_only() {
        assertThat(llm(LlmProvider.OPENAI, WIF).usability())
                .isEqualTo(LlmUsability.WORKLOAD_IDENTITY_NOT_SUPPORTED);
    }

    @Test
    void disabled_still_wins() {
        var llm = llm(LlmProvider.ANTHROPIC, WIF);
        llm.update(llm.getName(), llm.getProvider(), llm.getModel(), null, llm.getSampling(),
                new Enabled(false), WIF);
        assertThat(llm.usability()).isEqualTo(LlmUsability.DISABLED);
    }

    @Test
    void switching_back_to_the_key_needs_the_key_again() {
        var llm = llm(LlmProvider.ANTHROPIC, WIF);
        llm.update(llm.getName(), llm.getProvider(), llm.getModel(), null, llm.getSampling(),
                Enabled.yes(), null);
        assertThat(llm.usesWorkloadIdentity()).isFalse();
        assertThat(llm.usability()).isEqualTo(LlmUsability.NO_CREDENTIAL);
    }

    @Test
    void blank_fields_are_absent() {
        var wif = new WorkloadIdentity(" org-1 ", "fdrl_1", "", "  ", "");
        assertThat(wif.organizationId()).isEqualTo("org-1");
        assertThat(wif.serviceAccountId()).isNull();
        assertThat(wif.workspaceId()).isNull();
        assertThat(wif.identityTokenFile()).isNull();
    }
}
