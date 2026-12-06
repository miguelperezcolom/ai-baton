package io.mateu.baton.agent.conversation;

import java.time.Instant;
import java.util.Map;

/** The values of an agent's declared state: per conversation, and per user and agent. */
public interface StateRepository {

    Map<String, Object> conversation(String conversationId);

    void saveConversation(String conversationId, Map<String, Object> values, Instant at);

    Map<String, Object> user(String ownerId, String agentId);

    void saveUser(String ownerId, String agentId, Map<String, Object> values, Instant at);

    void forgetUser(String ownerId, String agentId);
}
