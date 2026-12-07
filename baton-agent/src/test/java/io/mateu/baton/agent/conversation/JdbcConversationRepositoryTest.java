package io.mateu.baton.agent.conversation;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.mateu.baton.agent.conversation.ConversationMessage.Role.ASSISTANT;
import static io.mateu.baton.agent.conversation.ConversationMessage.Role.STATE;
import static io.mateu.baton.agent.conversation.ConversationMessage.Role.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The schema as Flyway applies it, on H2 in PostgreSQL mode, in a schema of its own. */
class JdbcConversationRepositoryTest {

    HikariDataSource dataSource;
    JdbcConversationRepository repository;

    @BeforeEach
    void setUp() {
        var url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        Flyway.configure().locations("classpath:db/agent").schemas("baton_agent").defaultSchema("baton_agent")
                .createSchemas(true).dataSource(url, "sa", "").load().migrate();
        dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(url);
        dataSource.setUsername("sa");
        dataSource.setSchema("baton_agent");
        repository = new JdbcConversationRepository(dataSource);
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    private static Conversation conversation(String id, String owner, String agent, Instant at) {
        return new Conversation(id, owner, owner, agent, agent, "t-" + id, at, at, 0, false, 0, 0, 0);
    }

    @Test
    void keeps_conversations_and_their_entries() {
        var t0 = Instant.parse("2026-12-06T10:00:00Z");
        repository.create(conversation("c1", "ana", "travel", t0));
        repository.append("c1", List.of(new ConversationMessage(0, USER, "hi", null),
                new ConversationMessage(0, ASSISTANT, "hello", null)), 10, 5, 15, t0.plusSeconds(5));
        repository.append("c1", List.of(new ConversationMessage(0, STATE, "{\"guests\":2}", null),
                new ConversationMessage(0, USER, "two of us", null),
                new ConversationMessage(0, ASSISTANT, "noted", null)), 1, 1, 2, t0.plusSeconds(9));

        var c = repository.find("c1").orElseThrow();
        assertEquals(4, c.messages());
        assertEquals(17, c.totalTokens());
        assertEquals(t0.plusSeconds(9), c.updated());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), repository.messages("c1").stream().map(ConversationMessage::seq).toList());
        assertEquals(List.of("hello", "two of us", "noted"),
                repository.last("c1", 3, List.of(USER, ASSISTANT)).stream().map(ConversationMessage::text).toList());
    }

    @Test
    void lists_pages_updates_and_deletes() {
        var t0 = Instant.parse("2026-12-06T10:00:00Z");
        repository.create(conversation("a", "ana", "travel", t0));
        repository.create(conversation("b", "ana", "billing", t0.plusSeconds(60)));
        repository.create(conversation("c", "bob", "travel", t0.plusSeconds(120)));
        repository.append("a", List.of(new ConversationMessage(0, USER, "x", null)), 0, 0, 0, t0.plusSeconds(1));

        assertEquals(List.of("b", "a"), repository.list("ana", null, false, null, 10).stream().map(Conversation::id).toList());
        assertEquals(List.of("a"), repository.list("ana", null, false, t0.plusSeconds(60), 10).stream().map(Conversation::id).toList());
        assertEquals(List.of("b"), repository.list("ana", "billing", false, null, 10).stream().map(Conversation::id).toList());

        repository.update("a", "Renamed", true);
        repository.update("a", null, null);
        var a = repository.find("a").orElseThrow();
        assertEquals("Renamed", a.title());
        assertTrue(a.archived());

        repository.delete("a");
        assertTrue(repository.find("a").isEmpty());
        assertTrue(repository.messages("a").isEmpty());
        assertEquals(1, repository.deleteUpdatedBefore(t0.plusSeconds(90)));
        assertEquals(List.of("c"), repository.list("bob", null, false, null, 10).stream().map(Conversation::id).toList());
    }
}
