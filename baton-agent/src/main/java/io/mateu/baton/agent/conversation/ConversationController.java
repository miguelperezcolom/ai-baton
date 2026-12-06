package io.mateu.baton.agent.conversation;

import io.mateu.baton.agent.identity.CallerIdentity;
import io.mateu.baton.agent.identity.JwtIdentityReader;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * The caller's own saved conversations: {@code /ai/api/conversations}. Each call needs the
 * caller's token, and shows only what is theirs: someone else's conversation is a 404, as one
 * that never was.
 *
 * <ul>
 *   <li>{@code GET ?agent=&archived=&before=&limit=}: newest first; {@code next} is the
 *       {@code before} of the following page, null at the end;</li>
 *   <li>{@code GET /{id}}: one, with its messages;</li>
 *   <li>{@code PATCH /{id}} {@code {"title"?, "archived"?}};</li>
 *   <li>{@code DELETE /{id}}: gone, with everything in it.</li>
 * </ul>
 */
@RestController
@RequestMapping("/ai/api/conversations")
@Profile("!workflow")
public class ConversationController {

    private final Conversations conversations;
    private final AgentStates states;
    private final JwtIdentityReader identities;

    public ConversationController(Conversations conversations, AgentStates states, JwtIdentityReader identities) {
        this.conversations = conversations;
        this.states = states;
        this.identities = identities;
    }

    public record Summary(String id, String agentId, String agentName, String title, Instant created,
                          Instant updated, int messages, boolean archived, long totalTokens) {

        static Summary of(Conversation c) {
            return new Summary(c.id(), c.agentId(), c.agentName(), c.title(), c.created(), c.updated(), c.messages(),
                    c.archived(), c.totalTokens());
        }
    }

    public record Page(List<Summary> items, Instant next) {
    }

    public record Entry(long seq, String role, String text, Instant created) {
    }

    /** {@code state}: what the conversation's state fields hold (the user-scoped ones are the user's memory). */
    public record Detail(Summary conversation, List<Entry> messages, Map<String, Object> state) {
    }

    public record Change(String title, Boolean archived) {
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String authorization,
                                  @RequestParam(value = "agent", required = false) String agent,
                                  @RequestParam(value = "archived", defaultValue = "false") boolean archived,
                                  @RequestParam(value = "before", required = false) String before,
                                  @RequestParam(value = "limit", defaultValue = "30") int limit) {
        var caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        Instant cursor;
        try {
            cursor = before == null || before.isBlank() ? null : Instant.parse(before);
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "before is an instant, e.g. 2026-12-06T10:00:00Z"));
        }
        int size = Math.max(1, Math.min(limit, 100));
        var found = conversations.list(caller, blank(agent), archived, cursor, size);
        var next = found.size() == size ? found.getLast().updated() : null;
        return ResponseEntity.ok(new Page(found.stream().map(Summary::of).toList(), next));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@RequestHeader(value = "Authorization", required = false) String authorization,
                                 @PathVariable("id") String id) {
        var caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        return conversations.get(caller, id)
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(new Detail(Summary.of(c), conversations.messages(c).stream()
                        .map(m -> new Entry(m.seq(), m.role().name(), m.text(), m.created())).toList(),
                        states.conversationValues(c))))
                .orElseGet(() -> notFound(id));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> change(@RequestHeader(value = "Authorization", required = false) String authorization,
                                    @PathVariable("id") String id, @RequestBody Change change) {
        var caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        var found = conversations.get(caller, id);
        if (found.isEmpty()) {
            return notFound(id);
        }
        if (change != null && change.title() != null && change.title().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "A title cannot be empty."));
        }
        conversations.update(found.get(), change == null ? null : change.title(), change == null ? null : change.archived());
        return ResponseEntity.ok(Summary.of(conversations.get(caller, id).orElseThrow()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@RequestHeader(value = "Authorization", required = false) String authorization,
                                    @PathVariable("id") String id) {
        CallerIdentity caller = identities.read(authorization);
        if (caller.userId() == null) {
            return unauthorized();
        }
        var found = conversations.get(caller, id);
        if (found.isEmpty()) {
            return notFound(id);
        }
        conversations.delete(found.get());
        return ResponseEntity.noContent().build();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "Your own token is needed: conversations are their owner's alone."));
    }

    private static ResponseEntity<?> notFound(String id) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "No conversation " + id + "."));
    }
}
