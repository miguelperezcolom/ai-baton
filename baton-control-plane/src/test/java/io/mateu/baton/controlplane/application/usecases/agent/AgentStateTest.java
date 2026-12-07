package io.mateu.baton.controlplane.application.usecases.agent;

import io.mateu.baton.controlplane.InMemoryRepositories;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentCommand;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentUseCase;
import io.mateu.baton.controlplane.application.usecases.agent.update.UpdateAgentCommand;
import io.mateu.baton.controlplane.application.usecases.agent.update.UpdateAgentUseCase;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An agent's declared state: checked when written, served as declared. */
class AgentStateTest {

    final InMemoryRepositories.Agents agents = new InMemoryRepositories.Agents();
    final InMemoryRepositories.Llms llms = new InMemoryRepositories.Llms();
    ResolveAgentConfigUseCase config;
    CreateAgentUseCase create;
    UpdateAgentUseCase update;

    @BeforeEach
    void setUp() {
        llms.save(InMemoryRepositories.usableLlm("llm"));
        config = new ResolveAgentConfigUseCase(agents, llms, new InMemoryRepositories.Mcps(),
                new InMemoryRepositories.Rags(), InMemoryRepositories.CIPHER);
        create = new CreateAgentUseCase(agents, llms);
        update = new UpdateAgentUseCase(agents, llms);
    }

    static Map<String, Object> booking() {
        var state = new LinkedHashMap<String, Object>();
        state.put("nights", Map.of("type", "integer", "min", 1, "max", 30));
        state.put("board", Map.of("type", "enum", "values", List.of("RO", "BB")));
        state.put("language", Map.of("type", "string", "scope", "user"));
        return state;
    }

    @Test
    void the_state_is_stored_in_normal_form_and_served_to_the_runtime() {
        create.handle(new CreateAgentCommand("booking", "Booking", "You book hotels.", "llm", List.of(), List.of(),
                List.of(), null, null, null, booking(), 12));
        var resolved = config.handle("booking");
        assertThat(resolved.state()).containsOnlyKeys("nights", "board", "language");
        assertThat(resolved.state().get("nights")).isEqualTo(Map.of("type", "integer", "min", 1L, "max", 30L));
        assertThat(resolved.state().get("language")).isEqualTo(Map.of("type", "string", "scope", "user"));
        assertThat(resolved.historyMessages()).isEqualTo(12);
        assertThat(resolved.warnings()).isEmpty();
    }

    @Test
    void a_declaration_it_cannot_honour_is_refused_with_the_field() {
        assertThatThrownBy(() -> create.handle(new CreateAgentCommand("booking", "Booking", "p", "llm", List.of(),
                List.of(), List.of(), null, null, null, Map.of("nights", Map.of("type", "integer", "min", 5, "max", 1)),
                null)))
                .hasMessage("state.nights: min 5 is greater than max 1");
        assertThat(agents.existsById(new AgentId("booking"))).isFalse();
        assertThatThrownBy(() -> create.handle(new CreateAgentCommand("booking", "Booking", "p", "llm", List.of(),
                List.of(), List.of(), null, null, null, Map.of(), 500)))
                .hasMessage("historyMessages is between 0 and 200");
    }

    @Test
    void an_update_without_state_makes_the_agent_stateless() {
        create.handle(new CreateAgentCommand("booking", "Booking", "p", "llm", List.of(), List.of(), List.of(),
                null, null, null, booking(), null));
        update.handle(new UpdateAgentCommand("booking", "Booking", "p", "llm", List.of(), List.of(), List.of(),
                null, true, null, null, null, null));
        assertThat(config.handle("booking").state()).isEmpty();
        assertThat(config.handle("booking").historyMessages()).isNull();
    }
}
