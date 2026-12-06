package io.mateu.baton.agent.conversation;

import io.mateu.baton.agent.identity.CallerIdentity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationsTest {

    static final CallerIdentity ANA = new CallerIdentity("sub-ana", "ana", List.of(), null);
    static final CallerIdentity BOB = new CallerIdentity("sub-bob", "bob", List.of(), null);

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T10:00:00Z"));
    final Conversations conversations = new Conversations(new InMemoryConversationRepository(), 4,
            Duration.ofDays(30), clock, new SimpleMeterRegistry());

    @Test
    void a_message_without_a_conversation_starts_one_and_the_next_continues_it() {
        var first = conversations.open(null, ANA, "tab-1", "travel", "Travel", "Find me a hotel in Palma\nfor two");
        assertTrue(first.started());
        assertEquals("Find me a hotel in Palma", first.conversation().title());
        assertEquals("ana", first.conversation().ownerName());
        conversations.record(first.conversation(), "Find me a hotel in Palma", "Which dates?", 10, 5, 15);

        // Another tab, the same person: it goes on.
        var again = conversations.open(first.conversation().id(), ANA, "tab-2", "travel", "Travel", "From the 3rd");
        assertFalse(again.started());
        assertEquals(first.conversation().id(), again.conversation().id());
        assertEquals(List.of(new UserMessage("Find me a hotel in Palma"), new AssistantMessage("Which dates?")),
                conversations.history(again.conversation()));
        assertEquals(15, conversations.tokens(first.conversation().id())[2]);
    }

    @Test
    void a_client_that_names_no_conversation_goes_on_with_its_tabs_until_it_asks_for_a_new_one() {
        var first = conversations.open(null, ANA, "tab-1", "travel", "Travel", "hi").conversation();
        assertEquals(first.id(), conversations.open(null, ANA, "tab-1", "travel", "Travel", "again").conversation().id());
        assertNotEquals(first.id(), conversations.open(null, ANA, "tab-2", "travel", "Travel", "hi").conversation().id());
        var fresh = conversations.open(null, true, ANA, "tab-1", "travel", "Travel", "new topic");
        assertTrue(fresh.started());
        assertEquals(fresh.conversation().id(),
                conversations.open(null, ANA, "tab-1", "travel", "Travel", "more").conversation().id());
    }

    @Test
    void a_question_is_kept_as_the_turn_starts_so_a_failed_turn_still_shows_it() {
        var c = conversations.open(null, ANA, "tab-1", "travel", "Travel", "Palma, 4 nights").conversation();
        conversations.ask(c, "Palma, 4 nights");
        // The model failed: no answer. The question is there, and so is the next one.
        assertEquals(1, conversations.get(ANA, c.id()).orElseThrow().messages());
        conversations.ask(c, "Are you there?");
        conversations.answer(c, "Yes. Which dates?", 10, 5, 15);
        assertEquals(List.of(new UserMessage("Palma, 4 nights"), new UserMessage("Are you there?"),
                new AssistantMessage("Yes. Which dates?")), conversations.history(c));
        var saved = conversations.get(ANA, c.id()).orElseThrow();
        assertEquals(3, saved.messages());
        assertEquals(15, saved.totalTokens());
    }

    @Test
    void an_a2a_context_is_one_conversation_per_caller_and_agent() {
        var first = conversations.openContext("ctx-1", ANA, "travel", "Travel", "Plan a trip");
        assertTrue(first.started());
        var again = conversations.openContext("ctx-1", ANA, "travel", "Travel", "And the hotel?");
        assertFalse(again.started());
        assertEquals(first.conversation().id(), again.conversation().id());
        assertNotEquals(first.conversation().id(),
                conversations.openContext("ctx-1", BOB, "travel", "Travel", "hi").conversation().id());
        assertNotEquals(first.conversation().id(),
                conversations.openContext("ctx-1", ANA, "billing", "Billing", "hi").conversation().id());
    }

    @Test
    void someone_elses_conversation_or_another_agents_starts_a_new_one() {
        var anas = conversations.open(null, ANA, "tab-1", "travel", "Travel", "hi").conversation();
        var bobs = conversations.open(anas.id(), BOB, "tab-9", "travel", "Travel", "hi");
        assertTrue(bobs.started());
        assertNotEquals(anas.id(), bobs.conversation().id());
        assertTrue(conversations.get(BOB, anas.id()).isEmpty());

        var otherAgent = conversations.open(anas.id(), ANA, "tab-1", "billing", "Billing", "hi");
        assertTrue(otherAgent.started());
        assertEquals("billing", otherAgent.conversation().agentId());

        var gone = conversations.open("no-such-id", ANA, "tab-1", "travel", "Travel", "hi");
        assertTrue(gone.started());
    }

    @Test
    void without_a_token_a_conversation_belongs_to_its_tab_and_is_never_listed() {
        var anonymous = CallerIdentity.anonymous();
        var c = conversations.open(null, anonymous, "tab-1", "travel", "Travel", "hi").conversation();
        assertTrue(c.anonymous());
        assertFalse(conversations.open(c.id(), anonymous, "tab-1", "travel", "Travel", "x").started());
        assertTrue(conversations.open(c.id(), anonymous, "tab-2", "travel", "Travel", "x").started());
    }

    @Test
    void the_model_sees_the_last_messages_only_and_the_owner_sees_everything() {
        var c = conversations.open(null, ANA, "tab-1", "travel", "Travel", "1").conversation();
        for (int i = 1; i <= 3; i++) {
            conversations.record(c, "q" + i, "a" + i, 1, 1, 2);
        }
        assertEquals(List.of(new UserMessage("q2"), new AssistantMessage("a2"), new UserMessage("q3"),
                new AssistantMessage("a3")), conversations.history(c));
        assertEquals(6, conversations.messages(c).size());
        assertEquals(6, conversations.get(ANA, c.id()).orElseThrow().messages());
    }

    @Test
    void the_owner_lists_renames_archives_and_deletes() {
        var older = conversations.open(null, ANA, "t", "travel", "Travel", "older").conversation();
        clock.advance(Duration.ofMinutes(1));
        var newer = conversations.open(null, ANA, "t", "billing", "Billing", "newer").conversation();
        conversations.open(null, BOB, "t", "travel", "Travel", "bob's");

        assertEquals(List.of(newer.id(), older.id()), ids(conversations.list(ANA, null, false, null, 10)));
        assertEquals(List.of(older.id()), ids(conversations.list(ANA, "travel", false, null, 10)));
        assertEquals(List.of(older.id()), ids(conversations.list(ANA, null, false, newer.updated(), 10)));

        conversations.update(older, "Palma in May", true);
        assertEquals("Palma in May", conversations.get(ANA, older.id()).orElseThrow().title());
        assertEquals(List.of(older.id()), ids(conversations.list(ANA, null, true, null, 10)));

        conversations.delete(newer);
        assertTrue(conversations.get(ANA, newer.id()).isEmpty());
    }

    @Test
    void old_conversations_go() {
        var c = conversations.open(null, ANA, "t", "travel", "Travel", "old").conversation();
        clock.advance(Duration.ofDays(31));
        var fresh = conversations.open(null, true, ANA, "t", "travel", "Travel", "new").conversation();
        assertEquals(1, conversations.purge());
        assertTrue(conversations.get(ANA, c.id()).isEmpty());
        assertTrue(conversations.get(ANA, fresh.id()).isPresent());
    }

    @Test
    void titles_are_one_line_cut_at_a_word() {
        assertEquals("New conversation", Conversations.title("  "));
        assertEquals("Hello there", Conversations.title("  Hello   there \n second line"));
        var cut = Conversations.title("word ".repeat(40));
        assertTrue(cut.endsWith("word…") && cut.length() <= Conversations.TITLE_LENGTH + 1, cut);
    }

    private static List<String> ids(List<Conversation> list) {
        return list.stream().map(Conversation::id).toList();
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
