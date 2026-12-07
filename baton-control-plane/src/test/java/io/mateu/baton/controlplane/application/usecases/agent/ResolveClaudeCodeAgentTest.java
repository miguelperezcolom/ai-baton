package io.mateu.baton.controlplane.application.usecases.agent;

import io.mateu.baton.controlplane.InMemoryRepositories;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentCommand;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentUseCase;
import io.mateu.baton.controlplane.application.usecases.budget.CheckBudgetUseCase;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSecret;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An agent that is Claude Code: no model, the account's owner only. */
class ResolveClaudeCodeAgentTest {

    final InMemoryRepositories.Agents agents = new InMemoryRepositories.Agents();
    final InMemoryRepositories.Llms llms = new InMemoryRepositories.Llms();
    final InMemoryRepositories.ClaudeCodeAccounts accounts = new InMemoryRepositories.ClaudeCodeAccounts();
    ResolveAgentConfigUseCase config;
    ResolveByContextUseCase resolve;
    CreateAgentUseCase create;

    @BeforeEach
    void setUp() {
        llms.save(InMemoryRepositories.usableLlm("llm"));
        config = new ResolveAgentConfigUseCase(agents, llms, new InMemoryRepositories.Mcps(),
                new InMemoryRepositories.Rags(), InMemoryRepositories.CIPHER);
        config.claudeCodeAccounts = accounts;
        config.claudeCodeBaseUrl = "http://baton-claude-code:8120/";
        var budgets = new CheckBudgetUseCase(null, null) {
            @Override
            public Verdict check(String agentId, String llmId, String userId, String tenant) {
                return new Verdict(true, null);
            }
        };
        resolve = new ResolveByContextUseCase(new InMemoryRepositories.Routes(), config, budgets, agents);
        create = new CreateAgentUseCase(agents, llms);
        create.claudeCodeAccounts = accounts;
        account("anas", "ana", false, true);
        create.handle(new CreateAgentCommand("my-code", "My Claude Code", "You work on my repos.", null,
                List.of(), List.of(), List.of(), null, null, "anas"));
    }

    void account(String id, String owner, boolean allowServiceCallers, boolean withToken) {
        var account = ClaudeCodeAccount.of(new ClaudeCodeAccountId(id), new Name(id), owner, null,
                new ClaudeCodeSettings(List.of(), "opus", null, null, null, null, 0, null, allowServiceCallers));
        if (withToken) {
            account.replaceToken(new ClaudeCodeSecret("enc:t"));
        }
        accounts.save(account);
    }

    ResolveAgentConfigUseCase.Resolved ask(String username, String userId) {
        return resolve.handle(new ResolveByContextUseCase.RequestContext(userId, List.of(), null, null, null,
                null, "my-code", username));
    }

    @Test
    void resolves_to_the_account_with_a_stand_in_model_and_no_key() {
        var resolved = ask("ana", "sub-ana");
        assertThat(resolved.claudeCode().accountId()).isEqualTo("anas");
        assertThat(resolved.claudeCode().owner()).isEqualTo("ana");
        assertThat(resolved.claudeCode().url()).isEqualTo("http://baton-claude-code:8120/accounts/anas");
        assertThat(resolved.llm().provider()).isEqualTo(ResolveAgentConfigUseCase.CLAUDE_CODE_PROVIDER);
        assertThat(resolved.llm().id()).isEqualTo("claude-code:anas");
        assertThat(resolved.llm().model()).isEqualTo("opus");
        assertThat(resolved.llm().apiKey()).isNull();
        assertThat(resolved.mcps()).isEmpty();
    }

    @Test
    void the_owner_is_matched_by_subject_too() {
        assertThat(ask(null, "ana").claudeCode()).isNotNull();
    }

    @Test
    void anybody_else_is_refused() {
        assertThatThrownBy(() -> ask("bob", "sub-bob"))
                .isInstanceOf(ResolveAgentConfigUseCase.AgentNotUsableException.class)
                .hasMessageContaining("ana's own Claude Code");
    }

    @Test
    void a_service_is_refused_unless_the_owner_allowed_it() {
        assertThatThrownBy(() -> ask("service-account-eventconductor-flows", "svc"))
                .isInstanceOf(ResolveAgentConfigUseCase.AgentNotUsableException.class);
        account("anas", "ana", true, true);
        assertThat(ask("service-account-eventconductor-flows", "svc").claudeCode()).isNotNull();
    }

    @Test
    void an_account_without_a_token_makes_the_agent_unusable_and_says_how_to_fix_it() {
        account("anas", "ana", false, false);
        assertThatThrownBy(() -> config.handle("my-code")).hasMessageContaining("claude setup-token");
    }

    @Test
    void an_agent_needs_a_model_or_an_existing_account() {
        assertThatThrownBy(() -> create.handle(new CreateAgentCommand("none", "None", "p", null,
                List.of(), List.of(), List.of(), null, null, null))).hasMessageContaining("No LLM");
        assertThatThrownBy(() -> create.handle(new CreateAgentCommand("ghost", "Ghost", "p", null,
                List.of(), List.of(), List.of(), null, null, "nobody"))).hasMessageContaining("No Claude Code account");
    }

    @Test
    void a_model_agent_resolves_as_before() {
        create.handle(new CreateAgentCommand("plain", "Plain", "p", "llm", List.of(), List.of(), List.of(), null));
        var resolved = config.handle("plain");
        assertThat(resolved.claudeCode()).isNull();
        assertThat(resolved.llm().id()).isEqualTo("llm");
    }
}
