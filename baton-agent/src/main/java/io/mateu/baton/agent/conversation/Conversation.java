package io.mateu.baton.agent.conversation;

import java.time.Instant;

/**
 * A conversation of one caller with one agent, kept on the server.
 *
 * <p>{@code ownerId} is the caller's token subject, or {@code anonymous:<sessionId>} for a call
 * without a token (a local run): such a conversation is never listed, and only that browser tab
 * can go on with it.
 */
public record Conversation(String id, String ownerId, String ownerName, String agentId, String agentName,
                           String title, Instant created, Instant updated, int messages, boolean archived,
                           long inputTokens, long outputTokens, long totalTokens) {

    public boolean anonymous() {
        return ownerId.startsWith(ANONYMOUS);
    }

    public static final String ANONYMOUS = "anonymous:";
}
