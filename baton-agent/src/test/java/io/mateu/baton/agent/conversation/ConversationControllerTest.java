package io.mateu.baton.agent.conversation;

import io.mateu.baton.agent.identity.CallerIdentity;
import io.mateu.baton.agent.identity.JwtIdentityReader;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConversationControllerTest {

    final InMemoryConversationRepository memory = new InMemoryConversationRepository();
    final Conversations conversations = Conversations.inMemory(memory);
    final AgentStates states = AgentStates.inMemory(memory);
    final JwtIdentityReader identities = new JwtIdentityReader(null) {
        @Override
        public CallerIdentity read(String authorization) {
            if (authorization == null) {
                return CallerIdentity.anonymous();
            }
            var who = authorization.replace("Bearer ", "");
            return new CallerIdentity("sub-" + who, who, List.of(), null);
        }
    };
    final ConversationController controller = new ConversationController(conversations, states, identities);

    @Test
    void the_owner_sees_theirs_and_nobody_else_does() {
        var ana = new CallerIdentity("sub-ana", "ana", List.of(), null);
        var c = conversations.open(null, ana, "t", "travel", "Travel", "Palma in May").conversation();
        conversations.record(c, "Palma in May", "For how many?", 1, 1, 2);

        var page = (ConversationController.Page) controller.list("Bearer ana", null, false, null, 30).getBody();
        assertEquals(1, page.items().size());
        assertEquals("Palma in May", page.items().getFirst().title());
        assertEquals(2, page.items().getFirst().messages());
        assertNull(page.next());

        var detail = (ConversationController.Detail) controller.get("Bearer ana", c.id()).getBody();
        assertEquals(List.of("USER", "ASSISTANT"), detail.messages().stream().map(ConversationController.Entry::role).toList());
        assertEquals("For how many?", detail.messages().getLast().text());

        assertEquals(404, controller.get("Bearer bob", c.id()).getStatusCode().value());
        assertEquals(404, controller.delete("Bearer bob", c.id()).getStatusCode().value());
        assertEquals(401, controller.list(null, null, false, null, 30).getStatusCode().value());
        assertEquals(0, ((ConversationController.Page) controller.list("Bearer bob", null, false, null, 30).getBody())
                .items().size());
        assertEquals(400, controller.list("Bearer ana", null, false, "yesterday", 30).getStatusCode().value());

        assertEquals(200, controller.change("Bearer ana", c.id(), new ConversationController.Change("May trip", true))
                .getStatusCode().value());
        assertEquals(400, controller.change("Bearer ana", c.id(), new ConversationController.Change(" ", null))
                .getStatusCode().value());
        var archived = (ConversationController.Page) controller.list("Bearer ana", null, true, null, 30).getBody();
        assertEquals("May trip", archived.items().getFirst().title());

        assertEquals(204, controller.delete("Bearer ana", c.id()).getStatusCode().value());
        assertEquals(404, controller.get("Bearer ana", c.id()).getStatusCode().value());
    }

    @Test
    void a_full_page_says_where_the_next_starts() {
        var ana = new CallerIdentity("sub-ana", "ana", List.of(), null);
        for (int i = 0; i < 3; i++) {
            conversations.open(null, true, ana, "t", "travel", "Travel", "c" + i);
        }
        var page = (ConversationController.Page) controller.list("Bearer ana", null, false, null, 2).getBody();
        assertEquals(2, page.items().size());
        assertEquals(page.items().getLast().updated(), page.next());
    }
}
