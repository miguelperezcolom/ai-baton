package io.mateu.baton.controlplane.application.usecases.agent;

import io.mateu.baton.controlplane.InMemoryRepositories;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentCommand;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentUseCase;
import io.mateu.baton.controlplane.domain.aggregates.llm.Llm;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.ModelName;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.WorkloadIdentity;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The agent is told which federation rule to use, and is given no key. */
class ResolveWorkloadIdentityAgentTest {

    final InMemoryRepositories.Agents agents = new InMemoryRepositories.Agents();
    final InMemoryRepositories.Llms llms = new InMemoryRepositories.Llms();
    ResolveAgentConfigUseCase config;

    @BeforeEach
    void setUp() {
        config = new ResolveAgentConfigUseCase(agents, llms, new InMemoryRepositories.Mcps(),
                new InMemoryRepositories.Rags(), InMemoryRepositories.CIPHER);
    }

    void llm(WorkloadIdentity wif) {
        var llm = Llm.of(new LlmId("claude"), new Name("Claude"), LlmProvider.ANTHROPIC,
                new ModelName("claude-haiku-5-5"), null, null);
        llm.update(llm.getName(), llm.getProvider(), llm.getModel(), null, llm.getSampling(), Enabled.yes(), wif);
        llms.save(llm);
        new CreateAgentUseCase(agents, llms).handle(new CreateAgentCommand("a", "A", "p", "claude",
                List.of(), List.of(), List.of(), null, null, null, null, null));
    }

    @Test
    void resolves_with_the_rule_and_no_key() {
        var wif = new WorkloadIdentity("org-1", "fdrl_1", "svac_1", "wrkspc_1", "/var/run/t");
        llm(wif);
        var resolved = config.handle("a");
        assertThat(resolved.llm().apiKey()).isNull();
        assertThat(resolved.llm().workloadIdentity()).isEqualTo(wif);
        assertThat(resolved.llm().provider()).isEqualTo("ANTHROPIC");
    }

    @Test
    void an_incomplete_one_is_refused_with_its_reason() {
        llm(new WorkloadIdentity("org-1", null, null, null, null));
        assertThatThrownBy(() -> config.handle("a"))
                .hasMessageContaining("workload identity incomplete");
    }
}
