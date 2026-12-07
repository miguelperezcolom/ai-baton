package io.mateu.baton.agent.conversation;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** State in memory, next to {@link InMemoryConversationRepository}. */
public class InMemoryStateRepository implements StateRepository {

    private final ConversationRepository conversations;
    private final Map<String, Map<String, Object>> byConversation = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> byUser = new ConcurrentHashMap<>();

    /** @param conversations so that a conversation's state goes with it */
    public InMemoryStateRepository(ConversationRepository conversations) {
        this.conversations = conversations;
    }

    @Override
    public Map<String, Object> conversation(String conversationId) {
        if (conversations.find(conversationId).isEmpty()) {
            byConversation.remove(conversationId);
            return Map.of();
        }
        return copy(byConversation.get(conversationId));
    }

    @Override
    public void saveConversation(String conversationId, Map<String, Object> values, Instant at) {
        byConversation.put(conversationId, copy(values));
    }

    @Override
    public Map<String, Object> user(String ownerId, String agentId) {
        return copy(byUser.get(ownerId + "\n" + agentId));
    }

    @Override
    public void saveUser(String ownerId, String agentId, Map<String, Object> values, Instant at) {
        byUser.put(ownerId + "\n" + agentId, copy(values));
    }

    @Override
    public void forgetUser(String ownerId, String agentId) {
        byUser.remove(ownerId + "\n" + agentId);
    }

    private static Map<String, Object> copy(Map<String, Object> m) {
        return m == null ? new LinkedHashMap<>() : new LinkedHashMap<>(m);
    }
}
