package io.mateu.baton.agent.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.mateu.baton.agent.ToolProgressListener;
import io.mateu.baton.commons.state.StateDefinition;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentStatesTest {

    static final ObjectMapper JSON = new ObjectMapper();

    static StateDefinition booking() {
        var state = new LinkedHashMap<String, Object>();
        state.put("destination", Map.of("type", "string", "description", "City or hotel"));
        state.put("nights", Map.of("type", "integer", "min", 1, "max", 30));
        state.put("language", Map.of("type", "string", "scope", "user"));
        return StateDefinition.parse(state);
    }

    final InMemoryConversationRepository memory = new InMemoryConversationRepository();
    final Conversations conversations = Conversations.inMemory(memory);
    final AgentStates states = AgentStates.inMemory(memory);

    Conversation open() {
        return conversations.open(null, true, ConversationsTest.ANA, "tab", "booking", "Booking", "hi").conversation();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> read(String json) throws Exception {
        return JSON.readValue(json, Map.class);
    }

    @Test
    void the_tool_saves_both_scopes_records_the_change_and_tells_the_stream() throws Exception {
        var c = open();
        var told = new ArrayList<AgentStates.Snapshot>();
        var tool = new StateTool(states, c, booking(), ToolProgressListener.NONE, told::add);

        var answer = read(tool.call("{\"destination\":\"Palma\",\"nights\":3,\"language\":\"es\"}"));
        assertEquals(List.of("destination", "nights", "language"), answer.get("saved"));
        assertEquals(Map.of("destination", "Palma", "nights", 3, "language", "es"), answer.get("state"));
        assertEquals(1, told.size());

        // A user-scoped field reaches the user's next conversation; the others do not.
        var next = open();
        var snapshot = states.snapshot(next, booking());
        assertEquals(Map.of(), snapshot.conversation());
        assertEquals(Map.of("language", "es"), snapshot.user());
        assertEquals(Map.of("language", "es"), states.memory("sub-ana", "booking"));

        // Recorded, not shown to the model.
        var entries = conversations.messages(c);
        assertEquals(ConversationMessage.Role.STATE, entries.getLast().role());
        assertTrue(entries.getLast().text().contains("\"nights\":{\"from\":null,\"to\":3}"), entries.getLast().text());
        assertTrue(conversations.history(c).isEmpty());
    }

    @Test
    void a_refused_update_changes_nothing_and_says_why() throws Exception {
        var c = open();
        var tool = new StateTool(states, c, booking(), ToolProgressListener.NONE, null);
        tool.call("{\"nights\":3}");
        var answer = read(tool.call("{\"nights\":45,\"destination\":\"Ibiza\"}"));
        assertTrue(String.valueOf(answer.get("error")).startsWith("Nothing was changed"));
        assertFalse(((List<?>) answer.get("problems")).isEmpty());
        assertEquals(Map.of("nights", 3), answer.get("state"));
        assertTrue(read(tool.call("not json")).containsKey("error"));
    }

    @Test
    void null_clears_a_field_and_the_same_value_is_no_change() throws Exception {
        var c = open();
        var tool = new StateTool(states, c, booking(), ToolProgressListener.NONE, null);
        tool.call("{\"nights\":3}");
        int entries = conversations.messages(c).size();
        assertEquals(List.of(), read(tool.call("{\"nights\":3}")).get("saved"));
        assertEquals(entries, conversations.messages(c).size());
        assertEquals(List.of("nights"), read(tool.call("{\"nights\":null}")).get("saved"));
        assertEquals(Map.of(), states.snapshot(c, booking()).conversation());
    }

    @Test
    void the_prompt_shows_every_field_and_what_it_holds() {
        var c = open();
        states.apply(c, booking(), Map.of("nights", 2));
        var prompt = StateTool.prompt(booking(), states.snapshot(c, booking()));
        assertTrue(prompt.contains("- destination (string): City or hotel = (not set)"), prompt);
        assertTrue(prompt.contains("- nights (integer 1..30) = 2"), prompt);
        assertTrue(prompt.contains("- language (string, user) = (not set)"), prompt);
    }

    @Test
    void a_field_no_longer_declared_is_not_shown() {
        var c = open();
        states.apply(c, booking(), Map.of("nights", 2, "destination", "Palma"));
        var smaller = StateDefinition.parse(Map.of("nights", Map.of("type", "integer")));
        assertEquals(Map.of("nights", 2L), states.snapshot(c, smaller).all(smaller));
    }

    @Test
    void in_postgresql_too() {
        var url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        Flyway.configure().locations("classpath:db/agent").schemas("baton_agent").defaultSchema("baton_agent")
                .createSchemas(true).dataSource(url, "sa", "").load().migrate();
        try (var dataSource = new HikariDataSource()) {
            dataSource.setJdbcUrl(url);
            dataSource.setUsername("sa");
            dataSource.setSchema("baton_agent");
            var repository = new JdbcConversationRepository(dataSource);
            var jdbc = new Conversations(repository, 20, java.time.Duration.ofDays(1), Clock.systemUTC(),
                    new SimpleMeterRegistry());
            var states = new AgentStates(new JdbcStateRepository(dataSource), repository, Clock.systemUTC(),
                    new SimpleMeterRegistry());
            var c = jdbc.open(null, ConversationsTest.ANA, "tab", "booking", "Booking", "hi").conversation();
            states.apply(c, booking(), Map.of("nights", 2, "language", "es"));
            states.apply(c, booking(), Map.of("nights", 4));
            assertEquals(Map.of("nights", 4), states.snapshot(c, booking()).conversation());
            assertEquals(Map.of("language", "es"), states.memory("sub-ana", "booking"));
            states.forget("sub-ana", "booking");
            assertEquals(Map.of(), states.memory("sub-ana", "booking"));
            // A deleted conversation takes its state with it.
            jdbc.delete(c);
            assertEquals(Map.of(), new JdbcStateRepository(dataSource).conversation(c.id()));
        }
    }
}
