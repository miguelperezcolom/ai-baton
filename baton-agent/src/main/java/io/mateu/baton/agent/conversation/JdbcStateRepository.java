package io.mateu.baton.agent.conversation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** State in PostgreSQL ({@code db/agent} V2), as JSON. */
public class JdbcStateRepository implements StateRepository {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {};

    private final DataSource dataSource;

    public JdbcStateRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Map<String, Object> conversation(String conversationId) {
        return read("SELECT state_json FROM conversation_state WHERE conversation_id = ?", conversationId);
    }

    @Override
    public void saveConversation(String conversationId, Map<String, Object> values, Instant at) {
        upsert("UPDATE conversation_state SET state_json = ?, updated = ? WHERE conversation_id = ?",
                "INSERT INTO conversation_state (state_json, updated, conversation_id) VALUES (?, ?, ?)",
                values, at, conversationId);
    }

    @Override
    public Map<String, Object> user(String ownerId, String agentId) {
        return read("SELECT state_json FROM agent_memory WHERE owner_id = ? AND agent_id = ?", ownerId, agentId);
    }

    @Override
    public void saveUser(String ownerId, String agentId, Map<String, Object> values, Instant at) {
        upsert("UPDATE agent_memory SET state_json = ?, updated = ? WHERE owner_id = ? AND agent_id = ?",
                "INSERT INTO agent_memory (state_json, updated, owner_id, agent_id) VALUES (?, ?, ?, ?)",
                values, at, ownerId, agentId);
    }

    @Override
    public void forgetUser(String ownerId, String agentId) {
        try (var c = dataSource.getConnection();
             var s = c.prepareStatement("DELETE FROM agent_memory WHERE owner_id = ? AND agent_id = ?")) {
            s.setString(1, ownerId);
            s.setString(2, agentId);
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("State store: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> read(String sql, String... keys) {
        try (var c = dataSource.getConnection(); var s = c.prepareStatement(sql)) {
            for (int i = 0; i < keys.length; i++) {
                s.setString(i + 1, keys[i]);
            }
            try (var rs = s.executeQuery()) {
                return rs.next() ? JSON.readValue(rs.getString(1), MAP) : new LinkedHashMap<>();
            }
        } catch (Exception e) {
            throw new IllegalStateException("State store: " + e.getMessage(), e);
        }
    }

    /** Update, and insert when there was nothing to update: one row per key, no vendor upsert. */
    private void upsert(String update, String insert, Map<String, Object> values, Instant at, String... keys) {
        try (var c = dataSource.getConnection()) {
            var json = JSON.writeValueAsString(values);
            int n;
            try (var s = c.prepareStatement(update)) {
                bind(s, json, at, keys);
                n = s.executeUpdate();
            }
            if (n == 0) {
                try (var s = c.prepareStatement(insert)) {
                    bind(s, json, at, keys);
                    s.executeUpdate();
                } catch (SQLException e) {
                    // Someone inserted it meanwhile: theirs and ours are the same turn's, update again.
                    try (var s = c.prepareStatement(update)) {
                        bind(s, json, at, keys);
                        s.executeUpdate();
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("State store: " + e.getMessage(), e);
        }
    }

    private static void bind(java.sql.PreparedStatement s, String json, Instant at, String... keys) throws SQLException {
        s.setString(1, json);
        s.setTimestamp(2, Timestamp.from(at));
        for (int i = 0; i < keys.length; i++) {
            s.setString(3 + i, keys[i]);
        }
    }
}
