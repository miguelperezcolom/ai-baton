package io.mateu.baton.controlplane;

import io.mateu.baton.controlplane.application.out.crypto.SecretCipher;
import io.mateu.baton.controlplane.application.out.repository.AgentRepository;
import io.mateu.baton.controlplane.application.out.repository.LlmRepository;
import io.mateu.baton.controlplane.application.out.repository.McpRepository;
import io.mateu.baton.controlplane.application.out.repository.RagRepository;
import io.mateu.baton.controlplane.application.out.repository.Repository;
import io.mateu.baton.controlplane.application.out.repository.RouteRepository;
import io.mateu.baton.controlplane.domain.aggregates.agent.Agent;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;
import io.mateu.baton.controlplane.domain.aggregates.llm.Llm;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.Credential;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.ModelName;
import io.mateu.baton.controlplane.domain.aggregates.mcp.Mcp;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.rag.Rag;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagId;
import io.mateu.baton.controlplane.domain.aggregates.route.Route;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.RouteId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** The catalogues' repositories as maps, for tests that exercise the use cases without a database. */
public final class InMemoryRepositories {

    private InMemoryRepositories() {}

    public static class InMemory<T, ID> implements Repository<T, ID> {
        final Map<ID, T> rows = new LinkedHashMap<>();
        final Function<T, ID> idOf;

        InMemory(Function<T, ID> idOf) {
            this.idOf = idOf;
        }

        @Override public T save(T aggregate) { rows.put(idOf.apply(aggregate), aggregate); return aggregate; }
        @Override public Optional<T> findById(ID id) { return Optional.ofNullable(rows.get(id)); }
        @Override public List<T> findAll() { return new ArrayList<>(rows.values()); }
        @Override public void deleteAllById(List<ID> ids) { ids.forEach(rows::remove); }
        @Override public boolean existsById(ID id) { return rows.containsKey(id); }
    }

    public static class Flows extends InMemory<io.mateu.baton.controlplane.domain.aggregates.flow.Flow,
            io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId>
            implements io.mateu.baton.controlplane.application.out.repository.FlowRepository {
        public Flows() { super(io.mateu.baton.controlplane.domain.aggregates.flow.Flow::getId); }
    }

    public static class ClaudeCodeAccounts extends InMemory<io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount,
            io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId>
            implements io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository {
        public ClaudeCodeAccounts() { super(io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount::getId); }
    }

    public static class Agents extends InMemory<Agent, AgentId> implements AgentRepository {
        public Agents() { super(Agent::getId); }
    }

    public static class Llms extends InMemory<Llm, LlmId> implements LlmRepository {
        public Llms() { super(Llm::getId); }
    }

    public static class Mcps extends InMemory<Mcp, McpId> implements McpRepository {
        public Mcps() { super(Mcp::getId); }
    }

    public static class Rags extends InMemory<Rag, RagId> implements RagRepository {
        public Rags() { super(Rag::getId); }
    }

    public static class Routes extends InMemory<Route, RouteId> implements RouteRepository {
        public Routes() { super(Route::getId); }

        @Override
        public List<Route> findEnabledOrderedByPriority() {
            return rows.values().stream().filter(Route::isUsable)
                    .sorted(Comparator.comparingInt(Route::getPriority)).toList();
        }
    }

    /** "Encrypts" by prefixing; enough to tell a decrypted key from a stored one. */
    public static final SecretCipher CIPHER = new SecretCipher() {
        @Override public String encrypt(String plainText) { return "enc:" + plainText; }
        @Override public String decrypt(String cipherText) {
            return cipherText == null ? null : cipherText.replaceFirst("^enc:", "");
        }
    };

    /** An Anthropic LLM with a key: usable. */
    public static Llm usableLlm(String id) {
        var llm = Llm.of(new LlmId(id), new Name(id), LlmProvider.ANTHROPIC, new ModelName("claude"), null, null);
        llm.replaceCredential(new Credential("enc:key"));
        return llm;
    }
}
