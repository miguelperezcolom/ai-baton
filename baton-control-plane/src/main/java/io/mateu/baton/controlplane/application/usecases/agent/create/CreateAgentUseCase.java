package io.mateu.baton.controlplane.application.usecases.agent.create;

import io.mateu.baton.controlplane.application.out.repository.AgentRepository;
import io.mateu.baton.controlplane.application.out.repository.LlmRepository;
import io.mateu.baton.controlplane.domain.aggregates.agent.Agent;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.SystemPrompt;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CreateAgentUseCase {

    final AgentRepository repository;
    final LlmRepository llmRepository;

    /**
     * Field-injected so the constructor (and every test that builds this) stays as it was: only
     * agents that name a Claude Code account need it.
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository claudeCodeAccounts;

    /**
     * An agent runs on a Claude Code account or on a model. With an account, the LLM is optional
     * and is checked only when given; without one, it is the one reference worth refusing on.
     */
    public static io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId engine(String claudeCodeAccountId, String llmId, LlmRepository llms,
                       io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository accounts) {
        if (claudeCodeAccountId != null && !claudeCodeAccountId.isBlank()) {
            var accountId = new io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId(claudeCodeAccountId.trim());
            if (accounts == null || !accounts.existsById(accountId)) {
                throw new IllegalArgumentException("No Claude Code account with id '" + claudeCodeAccountId + "'");
            }
            if (llmId != null && !llmId.isBlank() && !llms.existsById(new LlmId(llmId))) {
                throw new IllegalArgumentException("No LLM with id '" + llmId + "'");
            }
            return accountId;
        }
        if (llmId == null || llmId.isBlank() || !llms.existsById(new LlmId(llmId))) {
            throw new IllegalArgumentException("No LLM with id '" + llmId + "'");
        }
        return null;
    }

    @Transactional
    public String handle(CreateAgentCommand command) {
        var id = new AgentId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException("An agent with id '" + command.id() + "' already exists");
        }
        // The one reference worth refusing on: an agent with nothing to answer with cannot be
        // served at all, where a missing MCP or RAG only makes it less capable.
        var accountId = engine(command.claudeCodeAccountId(), command.llmId(), llmRepository, claudeCodeAccounts);
        var llmId = command.llmId() == null || command.llmId().isBlank() ? null : new LlmId(command.llmId());
        var agent = Agent.of(id, new Name(command.name()),
                new SystemPrompt(command.systemPrompt()), llmId,
                ids(command.mcpIds(), McpId::new), ids(command.ragIds(), RagId::new),
                ids(command.peerAgentIds(), AgentId::new), command.description());
        agent.runOn(accountId);
        agent.defineOutputSchema(command.outputSchema());
        agent.defineState(command.state());
        agent.keepHistory(command.historyMessages());
        repository.save(agent);
        return id.value();
    }

    public static <T> List<T> ids(List<String> raw, java.util.function.Function<String, T> factory) {
        return raw == null ? List.of() : raw.stream().filter(s -> s != null && !s.isBlank())
                .map(factory).toList();
    }
}
