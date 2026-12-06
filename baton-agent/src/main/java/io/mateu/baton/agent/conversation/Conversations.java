package io.mateu.baton.agent.conversation;

import io.mateu.baton.agent.identity.CallerIdentity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Saved conversations: which one a chat message belongs to, what the model is shown of it, and
 * what is kept of each turn. See STATEFUL-CHAT-PLAN.md.
 *
 * <ul>
 *   <li>A message names its conversation ({@code conversationId}) or starts one.</li>
 *   <li>A conversation is its owner's alone: someone else's id, or an id that is gone, starts a
 *       new one, exactly as no id would. Nothing tells the caller that the other one exists.</li>
 *   <li>A conversation is with one agent: a message that the routes send to another agent starts
 *       a new conversation rather than mixing two agents' histories.</li>
 * </ul>
 */
public class Conversations {

    private static final Logger log = LoggerFactory.getLogger(Conversations.class);
    static final int TITLE_LENGTH = 80;

    private final ConversationRepository repository;
    private final int historyMessages;
    private final Duration retention;
    private final Clock clock;
    private final Counter created;
    private final MeterRegistry meters;

    public Conversations(ConversationRepository repository, int historyMessages, Duration retention, Clock clock,
                         MeterRegistry meters) {
        this.repository = repository;
        this.historyMessages = historyMessages;
        this.retention = retention;
        this.clock = clock;
        this.meters = meters;
        this.created = Counter.builder("baton_agent_conversations_created").description("Conversations started")
                .register(meters);
    }

    /** In memory, 20 messages of history, 180 days: a test or a dev instance. */
    public static Conversations inMemory() {
        return inMemory(new InMemoryConversationRepository());
    }

    public static Conversations inMemory(ConversationRepository repository) {
        return new Conversations(repository, 20, Duration.ofDays(180), Clock.systemUTC(), new SimpleMeterRegistry());
    }

    /** The conversation a message goes to, and whether it was just started. */
    public record Opened(Conversation conversation, boolean started) {
    }

    /**
     * @param requested  the conversation the message names, or null
     * @param sessionId  the browser tab, which owns the conversations of a caller without a token
     */
    public Opened open(String requested, CallerIdentity caller, String sessionId, String agentId, String agentName,
                       String firstMessage) {
        return open(requested, false, caller, sessionId, agentId, agentName, firstMessage);
    }

    /**
     * @param fresh true to start a new conversation even when the tab has one. Without it, a message
     *              that names no conversation goes on with the tab's last one: a chat client that
     *              does not know about conversations keeps its history, as before they were saved.
     */
    public Opened open(String requested, boolean fresh, CallerIdentity caller, String sessionId, String agentId,
                       String agentName, String firstMessage) {
        var owner = ownerOf(caller, sessionId);
        var tabKey = sessionId == null || sessionId.isBlank() ? null : owner + "\n" + agentId + "\n" + sessionId;
        if ((requested == null || requested.isBlank()) && !fresh && tabKey != null) {
            requested = lastOfTab.get(tabKey);
        }
        var opened = openOrStart(requested, caller, owner, agentId, agentName, firstMessage);
        if (tabKey != null) {
            lastOfTab.put(tabKey, opened.conversation().id());
        }
        return opened;
    }

    /** The last conversation of each tab (owner, agent, session): bounded, in this replica's memory. */
    private final java.util.Map<String, String> lastOfTab = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String> eldest) {
                    return size() > 10_000;
                }
            });

    private Opened openOrStart(String requested, CallerIdentity caller, String owner, String agentId, String agentName,
                               String firstMessage) {
        if (requested != null && !requested.isBlank()) {
            var found = timed("find", () -> repository.find(requested.strip()));
            if (found.isPresent() && found.get().ownerId().equals(owner) && found.get().agentId().equals(agentId)) {
                return new Opened(found.get(), false);
            }
            if (found.isPresent() && found.get().ownerId().equals(owner)) {
                log.info("Conversation {} is with {}, the message went to {}: a new conversation",
                        requested, found.get().agentId(), agentId);
            }
        }
        var now = clock.instant();
        var conversation = new Conversation(UUID.randomUUID().toString(), owner,
                caller.username() != null ? caller.username() : caller.userId(), agentId, agentName,
                title(firstMessage), now, now, 0, false, 0, 0, 0);
        timed("create", () -> {
            repository.create(conversation);
            return null;
        });
        created.increment();
        return new Opened(conversation, true);
    }

    /**
     * The conversation of an A2A {@code contextId}: the caller's, with that agent. Its id is derived
     * from the three, so the same context comes back to it and nobody else's context can reach it.
     */
    public Opened openContext(String contextId, CallerIdentity caller, String agentId, String agentName,
                              String firstMessage) {
        var owner = ownerOf(caller, "a2a:" + contextId);
        var id = "a2a-" + UUID.nameUUIDFromBytes((owner + "\n" + agentId + "\n" + contextId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var found = timed("find", () -> repository.find(id));
        if (found.isPresent()) {
            return new Opened(found.get(), false);
        }
        var now = clock.instant();
        var conversation = new Conversation(id, owner,
                caller.username() != null ? caller.username() : caller.userId(), agentId, agentName,
                title(firstMessage), now, now, 0, false, 0, 0, 0);
        try {
            timed("create", () -> {
                repository.create(conversation);
                return null;
            });
        } catch (RuntimeException e) {
            // Two calls of one context at once: the other one created it.
            var again = repository.find(id);
            if (again.isPresent()) {
                return new Opened(again.get(), false);
            }
            throw e;
        }
        created.increment();
        return new Opened(conversation, true);
    }

    /** What the model is shown: the last messages said, oldest first. */
    public List<Message> history(Conversation conversation) {
        return history(conversation, null);
    }

    /** @param window the agent's own window, or null for this runtime's default */
    public List<Message> history(Conversation conversation, Integer window) {
        int size = window == null ? historyMessages : window;
        if (size <= 0) {
            return List.of();
        }
        var last = timed("history", () -> repository.last(conversation.id(), size,
                List.of(ConversationMessage.Role.USER, ConversationMessage.Role.ASSISTANT)));
        var out = new ArrayList<Message>(last.size());
        for (var m : last) {
            out.add(m.role() == ConversationMessage.Role.USER ? new UserMessage(m.text()) : new AssistantMessage(m.text()));
        }
        return out;
    }

    /**
     * The question, kept as the turn starts (after its history was read): if the model then fails,
     * times out or the user leaves, the conversation still says what was asked, next to whatever
     * the turn did to the state.
     */
    public void ask(Conversation conversation, String asked) {
        append(conversation, ConversationMessage.Role.USER, asked, 0, 0, 0);
    }

    /** The turn's answer and what the whole turn cost. */
    public void answer(Conversation conversation, String answered, long inputTokens, long outputTokens,
                       long totalTokens) {
        append(conversation, ConversationMessage.Role.ASSISTANT, answered, inputTokens, outputTokens, totalTokens);
    }

    private void append(Conversation conversation, ConversationMessage.Role role, String text, long inputTokens,
                        long outputTokens, long totalTokens) {
        try {
            timed("append", () -> {
                repository.append(conversation.id(), List.of(new ConversationMessage(0, role, text, null)),
                        inputTokens, outputTokens, totalTokens, clock.instant());
                return null;
            });
        } catch (RuntimeException e) {
            // Losing a message's record is bad; failing the turn over it would be worse.
            log.error("Conversation {}: {} not saved: {}", conversation.id(), role, e.getMessage());
        }
    }

    /** A whole turn at once: what was asked, what was answered, what it cost. */
    public void record(Conversation conversation, String asked, String answered, long inputTokens, long outputTokens,
                       long totalTokens) {
        var entries = List.of(
                new ConversationMessage(0, ConversationMessage.Role.USER, asked, null),
                new ConversationMessage(0, ConversationMessage.Role.ASSISTANT, answered, null));
        try {
            timed("append", () -> {
                repository.append(conversation.id(), entries, inputTokens, outputTokens, totalTokens, clock.instant());
                return null;
            });
        } catch (RuntimeException e) {
            // The answer has been given; losing its record is bad, failing the turn would be worse.
            log.error("Conversation {}: turn not saved: {}", conversation.id(), e.getMessage());
        }
    }

    /** The conversation's tokens so far, this turn's included. */
    public long[] tokens(String conversationId) {
        return repository.find(conversationId)
                .map(c -> new long[]{c.inputTokens(), c.outputTokens(), c.totalTokens()})
                .orElse(new long[]{0, 0, 0});
    }

    // ---- the owner's view ------------------------------------------------------------------

    public List<Conversation> list(CallerIdentity caller, String agentId, boolean archived, Instant before, int limit) {
        return repository.list(caller.userId(), agentId, archived, before, Math.max(1, Math.min(limit, 100)));
    }

    /** One of the caller's conversations, or empty: someone else's is as absent as one that never was. */
    public Optional<Conversation> get(CallerIdentity caller, String id) {
        return repository.find(id).filter(c -> c.ownerId().equals(caller.userId()));
    }

    public List<ConversationMessage> messages(Conversation conversation) {
        return repository.messages(conversation.id());
    }

    public void update(Conversation conversation, String title, Boolean archived) {
        repository.update(conversation.id(), title == null ? null : title(title), archived);
    }

    public void delete(Conversation conversation) {
        repository.delete(conversation.id());
        log.info("Conversation {} deleted by its owner", conversation.id());
    }

    /** Drops what has not been touched for the retention period. */
    public int purge() {
        int n = repository.deleteUpdatedBefore(clock.instant().minus(retention));
        if (n > 0) {
            log.info("{} conversation(s) older than {} days deleted", n, retention.toDays());
        }
        return n;
    }

    // ---- helpers ---------------------------------------------------------------------------

    static String ownerOf(CallerIdentity caller, String sessionId) {
        if (caller.userId() != null) {
            return caller.userId();
        }
        return Conversation.ANONYMOUS + (sessionId == null || sessionId.isBlank() ? UUID.randomUUID() : sessionId);
    }

    /** The first line of the first message, cut at a word. */
    static String title(String text) {
        if (text == null || text.isBlank()) {
            return "New conversation";
        }
        var line = text.strip().lines().findFirst().orElse("").strip().replaceAll("\\s+", " ");
        if (line.length() <= TITLE_LENGTH) {
            return line.isEmpty() ? "New conversation" : line;
        }
        var cut = line.substring(0, TITLE_LENGTH);
        int space = cut.lastIndexOf(' ');
        return (space > TITLE_LENGTH / 2 ? cut.substring(0, space) : cut) + "…";
    }

    private <T> T timed(String operation, Supplier<T> work) {
        var sample = Timer.start(meters);
        var outcome = "ok";
        try {
            return work.get();
        } catch (RuntimeException e) {
            outcome = "error";
            throw e;
        } finally {
            sample.stop(Timer.builder("baton_agent_conversation_store").description("Conversation store operations")
                    .tag("operation", operation).tag("outcome", outcome).register(meters));
        }
    }
}
