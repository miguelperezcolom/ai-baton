package io.mateu.baton.agent.conversation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conversations in memory: a dev instance without a database. Lost on a restart and not shared
 * between replicas, as conversations always were before; bounded, the least recently updated go
 * first.
 */
public class InMemoryConversationRepository implements ConversationRepository {

    private final int maxConversations;
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final Map<String, List<ConversationMessage>> entries = new ConcurrentHashMap<>();

    public InMemoryConversationRepository() {
        this(5_000);
    }

    public InMemoryConversationRepository(int maxConversations) {
        this.maxConversations = maxConversations;
    }

    @Override
    public synchronized void create(Conversation conversation) {
        if (conversations.size() >= maxConversations) {
            conversations.values().stream().min(Comparator.comparing(Conversation::updated))
                    .ifPresent(oldest -> delete(oldest.id()));
        }
        conversations.put(conversation.id(), conversation);
        entries.put(conversation.id(), new ArrayList<>());
    }

    @Override
    public Optional<Conversation> find(String id) {
        return Optional.ofNullable(conversations.get(id));
    }

    @Override
    public List<Conversation> list(String ownerId, String agentId, boolean archived, Instant before, int limit) {
        return conversations.values().stream()
                .filter(c -> c.ownerId().equals(ownerId))
                .filter(c -> agentId == null || agentId.equals(c.agentId()))
                .filter(c -> c.archived() == archived)
                .filter(c -> before == null || c.updated().isBefore(before))
                .sorted(Comparator.comparing(Conversation::updated).reversed())
                .limit(limit)
                .toList();
    }

    @Override
    public synchronized void append(String id, List<ConversationMessage> added, long inputTokens, long outputTokens,
                                    long totalTokens, Instant at) {
        var c = conversations.get(id);
        if (c == null) {
            return;
        }
        var list = entries.get(id);
        long seq = list.isEmpty() ? 0 : list.getLast().seq();
        for (var e : added) {
            list.add(new ConversationMessage(++seq, e.role(), e.text(), at));
        }
        int counted = (int) added.stream().filter(e -> e.role() != ConversationMessage.Role.STATE).count();
        conversations.put(id, new Conversation(c.id(), c.ownerId(), c.ownerName(), c.agentId(), c.agentName(),
                c.title(), c.created(), at, c.messages() + counted, c.archived(), c.inputTokens() + inputTokens,
                c.outputTokens() + outputTokens, c.totalTokens() + totalTokens));
    }

    @Override
    public synchronized List<ConversationMessage> last(String id, int limit, List<ConversationMessage.Role> roles) {
        var list = entries.getOrDefault(id, List.of()).stream().filter(e -> roles.contains(e.role())).toList();
        return List.copyOf(list.subList(Math.max(0, list.size() - limit), list.size()));
    }

    @Override
    public synchronized List<ConversationMessage> messages(String id) {
        return List.copyOf(entries.getOrDefault(id, List.of()));
    }

    @Override
    public synchronized void update(String id, String title, Boolean archived) {
        var c = conversations.get(id);
        if (c == null) {
            return;
        }
        conversations.put(id, new Conversation(c.id(), c.ownerId(), c.ownerName(), c.agentId(), c.agentName(),
                title != null ? title : c.title(), c.created(), c.updated(), c.messages(),
                archived != null ? archived : c.archived(), c.inputTokens(), c.outputTokens(), c.totalTokens()));
    }

    @Override
    public synchronized void delete(String id) {
        conversations.remove(id);
        entries.remove(id);
    }

    @Override
    public synchronized int deleteUpdatedBefore(Instant cutoff) {
        var old = conversations.values().stream().filter(c -> c.updated().isBefore(cutoff)).map(Conversation::id).toList();
        old.forEach(this::delete);
        return old.size();
    }
}
