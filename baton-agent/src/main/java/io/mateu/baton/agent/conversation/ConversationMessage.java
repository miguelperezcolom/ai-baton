package io.mateu.baton.agent.conversation;

import java.time.Instant;

/**
 * One entry of a conversation: what the user said, what the agent answered, or (role
 * {@code STATE}) a change of the agent's state, kept for the record and never sent to the model.
 */
public record ConversationMessage(long seq, Role role, String text, Instant created) {

    public enum Role { USER, ASSISTANT, STATE }
}
