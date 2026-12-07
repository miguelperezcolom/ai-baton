package io.mateu.baton.agent.conversation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Where conversations are kept: PostgreSQL when configured, memory otherwise. */
public interface ConversationRepository {

    void create(Conversation conversation);

    Optional<Conversation> find(String id);

    /**
     * The owner's conversations, most recently updated first.
     *
     * @param agentId  only this agent's, or null for all
     * @param archived only archived ones, or only the others
     * @param before   only those updated before this (the cursor), or null
     */
    List<Conversation> list(String ownerId, String agentId, boolean archived, Instant before, int limit);

    /** Appends entries and adds the tokens, in one go. */
    void append(String id, List<ConversationMessage> entries, long inputTokens, long outputTokens, long totalTokens,
                Instant at);

    /** The last {@code limit} entries of these roles, oldest first. */
    List<ConversationMessage> last(String id, int limit, List<ConversationMessage.Role> roles);

    /** Every entry, oldest first. */
    List<ConversationMessage> messages(String id);

    void update(String id, String title, Boolean archived);

    void delete(String id);

    /** @return how many were deleted */
    int deleteUpdatedBefore(Instant cutoff);
}
