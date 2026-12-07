package io.mateu.baton.agent.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.commons.state.StateDefinition;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An agent's state at run time: what its declared fields hold in a conversation (and, for the
 * user-scoped ones, across the user's conversations with it), and every change to them.
 *
 * <p>Values of fields the agent no longer declares are not shown and are dropped at the next
 * change. Each change is also kept in the conversation as a {@code STATE} entry, which fields went
 * from what to what, for the record; the model never sees those entries, only the current state.
 */
public class AgentStates {

    private static final Logger log = LoggerFactory.getLogger(AgentStates.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final StateRepository repository;
    private final ConversationRepository conversations;
    private final Clock clock;
    private final MeterRegistry meters;

    public AgentStates(StateRepository repository, ConversationRepository conversations, Clock clock,
                       MeterRegistry meters) {
        this.repository = repository;
        this.conversations = conversations;
        this.clock = clock;
        this.meters = meters;
    }

    public static AgentStates inMemory(ConversationRepository conversations) {
        return new AgentStates(new InMemoryStateRepository(conversations), conversations, Clock.systemUTC(),
                new SimpleMeterRegistry());
    }

    /** The current values, both scopes, of the declared fields only. */
    public record Snapshot(Map<String, Object> conversation, Map<String, Object> user) {

        /** Both scopes in one map, in the declaration's order. */
        public Map<String, Object> all(StateDefinition definition) {
            var out = new LinkedHashMap<String, Object>();
            for (var f : definition.fields()) {
                var from = f.scope() == StateDefinition.Scope.USER ? user : conversation;
                if (from.containsKey(f.name())) {
                    out.put(f.name(), from.get(f.name()));
                }
            }
            return out;
        }
    }

    public Snapshot snapshot(Conversation conversation, StateDefinition definition) {
        if (definition.isEmpty()) {
            return new Snapshot(Map.of(), Map.of());
        }
        return new Snapshot(declared(repository.conversation(conversation.id()), definition, StateDefinition.Scope.CONVERSATION),
                declared(repository.user(conversation.ownerId(), conversation.agentId()), definition, StateDefinition.Scope.USER));
    }

    /** A change from one field: what it held, what it holds now. */
    public record Change(String field, Object from, Object to) {
    }

    /** What an update did: refused with the reasons, or applied with the new state. */
    public record Applied(boolean valid, List<String> errors, Snapshot state, List<Change> changes) {
    }

    public Applied apply(Conversation conversation, StateDefinition definition, Map<String, ?> requested) {
        var check = definition.check(requested);
        if (!check.valid()) {
            count(conversation, "invalid");
            return new Applied(false, check.errors(), snapshot(conversation, definition), List.of());
        }
        var before = snapshot(conversation, definition);
        var conv = new LinkedHashMap<>(before.conversation());
        var user = new LinkedHashMap<>(before.user());
        var changes = new java.util.ArrayList<Change>();
        merge(conv, check.conversation(), changes);
        merge(user, check.user(), changes);
        if (changes.isEmpty()) {
            count(conversation, "unchanged");
            return new Applied(true, List.of(), before, List.of());
        }
        var now = clock.instant();
        if (!check.conversation().isEmpty()) {
            repository.saveConversation(conversation.id(), conv, now);
        }
        if (!check.user().isEmpty()) {
            repository.saveUser(conversation.ownerId(), conversation.agentId(), user, now);
        }
        try {
            var record = new LinkedHashMap<String, Object>();
            for (var c : changes) {
                var change = new LinkedHashMap<String, Object>();
                change.put("from", c.from());
                change.put("to", c.to());
                record.put(c.field(), change);
            }
            conversations.append(conversation.id(), List.of(new ConversationMessage(0, ConversationMessage.Role.STATE,
                    JSON.writeValueAsString(record), null)), 0, 0, 0, now);
        } catch (Exception e) {
            log.warn("Conversation {}: the state change was applied but not recorded: {}", conversation.id(), e.getMessage());
        }
        count(conversation, "ok");
        return new Applied(true, List.of(), new Snapshot(conv, user), changes);
    }

    /** What a conversation's state holds, as stored. */
    public Map<String, Object> conversationValues(Conversation conversation) {
        return repository.conversation(conversation.id());
    }

    /** What the user keeps with an agent ("what it remembers about me"). */
    public Map<String, Object> memory(String ownerId, String agentId) {
        return repository.user(ownerId, agentId);
    }

    public void forget(String ownerId, String agentId) {
        repository.forgetUser(ownerId, agentId);
        log.info("Agent {}: what it kept about a user was forgotten at their request", agentId);
    }

    private static void merge(Map<String, Object> into, Map<String, Object> changes, List<Change> out) {
        for (var e : changes.entrySet()) {
            var from = into.get(e.getKey());
            if (Objects.equals(from, e.getValue()) && (e.getValue() != null || !into.containsKey(e.getKey()))) {
                continue;
            }
            if (e.getValue() == null) {
                into.remove(e.getKey());
            } else {
                into.put(e.getKey(), e.getValue());
            }
            out.add(new Change(e.getKey(), from, e.getValue()));
        }
    }

    private static Map<String, Object> declared(Map<String, Object> values, StateDefinition definition,
                                                StateDefinition.Scope scope) {
        var out = new LinkedHashMap<String, Object>();
        for (var f : definition.fields(scope)) {
            if (values.containsKey(f.name()) && values.get(f.name()) != null) {
                out.put(f.name(), values.get(f.name()));
            }
        }
        return out;
    }

    private void count(Conversation conversation, String outcome) {
        Counter.builder("baton_agent_state_updates").description("update_state calls by outcome")
                .tag("agent", conversation.agentId()).tag("outcome", outcome).register(meters).increment();
    }
}
