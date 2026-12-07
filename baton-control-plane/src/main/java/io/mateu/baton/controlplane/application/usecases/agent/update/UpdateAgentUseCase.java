package io.mateu.baton.controlplane.application.usecases.agent.update;

import io.mateu.baton.controlplane.application.out.repository.AgentRepository;
import io.mateu.baton.controlplane.application.out.repository.LlmRepository;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentUseCase;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.SystemPrompt;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateAgentUseCase {

    final AgentRepository repository;
    final LlmRepository llmRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository claudeCodeAccounts;

    @Transactional
    public void handle(UpdateAgentCommand command) {
        var agent = repository.findById(new AgentId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException("No agent with id '" + command.id() + "'"));
        var accountId = CreateAgentUseCase.engine(command.claudeCodeAccountId(), command.llmId(),
                llmRepository, claudeCodeAccounts);
        var llmId = command.llmId() == null || command.llmId().isBlank() ? null : new LlmId(command.llmId());
        agent.update(new Name(command.name()), new SystemPrompt(command.systemPrompt()), llmId,
                CreateAgentUseCase.ids(command.mcpIds(), McpId::new),
                CreateAgentUseCase.ids(command.ragIds(), RagId::new),
                CreateAgentUseCase.ids(command.peerAgentIds(), AgentId::new),
                command.description(), new Enabled(command.enabled()));
        agent.runOn(accountId);
        agent.defineOutputSchema(command.outputSchema());
        agent.defineState(command.state());
        agent.keepHistory(command.historyMessages());
        repository.save(agent);
    }
}
