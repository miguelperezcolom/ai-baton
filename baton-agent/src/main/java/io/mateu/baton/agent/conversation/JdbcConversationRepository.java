package io.mateu.baton.agent.conversation;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Conversations in PostgreSQL (schema in {@code db/agent}, applied by Flyway at start). */
public class JdbcConversationRepository implements ConversationRepository {

    private static final String COLUMNS = "id, owner_id, owner_name, agent_id, agent_name, title, created, updated, "
            + "messages, archived, input_tokens, output_tokens, total_tokens";

    private final DataSource dataSource;

    public JdbcConversationRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void create(Conversation c) {
        run("INSERT INTO conversation (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", s -> {
            s.setString(1, c.id());
            s.setString(2, c.ownerId());
            s.setString(3, c.ownerName());
            s.setString(4, c.agentId());
            s.setString(5, c.agentName());
            s.setString(6, c.title());
            s.setTimestamp(7, Timestamp.from(c.created()));
            s.setTimestamp(8, Timestamp.from(c.updated()));
            s.setInt(9, c.messages());
            s.setBoolean(10, c.archived());
            s.setLong(11, c.inputTokens());
            s.setLong(12, c.outputTokens());
            s.setLong(13, c.totalTokens());
            s.executeUpdate();
            return null;
        });
    }

    @Override
    public Optional<Conversation> find(String id) {
        return run("SELECT " + COLUMNS + " FROM conversation WHERE id = ?", s -> {
            s.setString(1, id);
            try (var rs = s.executeQuery()) {
                return rs.next() ? Optional.of(conversation(rs)) : Optional.empty();
            }
        });
    }

    @Override
    public List<Conversation> list(String ownerId, String agentId, boolean archived, Instant before, int limit) {
        var sql = new StringBuilder("SELECT " + COLUMNS + " FROM conversation WHERE owner_id = ? AND archived = ?");
        if (agentId != null) {
            sql.append(" AND agent_id = ?");
        }
        if (before != null) {
            sql.append(" AND updated < ?");
        }
        sql.append(" ORDER BY updated DESC LIMIT ?");
        return run(sql.toString(), s -> {
            int i = 1;
            s.setString(i++, ownerId);
            s.setBoolean(i++, archived);
            if (agentId != null) {
                s.setString(i++, agentId);
            }
            if (before != null) {
                s.setTimestamp(i++, Timestamp.from(before));
            }
            s.setInt(i, limit);
            var out = new ArrayList<Conversation>();
            try (var rs = s.executeQuery()) {
                while (rs.next()) {
                    out.add(conversation(rs));
                }
            }
            return out;
        });
    }

    @Override
    public void append(String id, List<ConversationMessage> entries, long inputTokens, long outputTokens,
                       long totalTokens, Instant at) {
        try (var c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                // The conversation's row is the lock: two turns of one conversation append in turn.
                try (var s = c.prepareStatement("SELECT id FROM conversation WHERE id = ? FOR UPDATE")) {
                    s.setString(1, id);
                    try (var rs = s.executeQuery()) {
                        if (!rs.next()) {
                            c.rollback();
                            return;
                        }
                    }
                }
                long seq;
                try (var s = c.prepareStatement("SELECT COALESCE(MAX(seq), 0) FROM conversation_message WHERE conversation_id = ?")) {
                    s.setString(1, id);
                    try (var rs = s.executeQuery()) {
                        rs.next();
                        seq = rs.getLong(1);
                    }
                }
                int counted = 0;
                try (var s = c.prepareStatement("INSERT INTO conversation_message (conversation_id, seq, role, text, created) VALUES (?,?,?,?,?)")) {
                    for (var e : entries) {
                        s.setString(1, id);
                        s.setLong(2, ++seq);
                        s.setString(3, e.role().name());
                        s.setString(4, e.text());
                        s.setTimestamp(5, Timestamp.from(at));
                        s.addBatch();
                        if (e.role() != ConversationMessage.Role.STATE) {
                            counted++;
                        }
                    }
                    s.executeBatch();
                }
                try (var s = c.prepareStatement("UPDATE conversation SET updated = ?, messages = messages + ?, "
                        + "input_tokens = input_tokens + ?, output_tokens = output_tokens + ?, "
                        + "total_tokens = total_tokens + ? WHERE id = ?")) {
                    s.setTimestamp(1, Timestamp.from(at));
                    s.setInt(2, counted);
                    s.setLong(3, inputTokens);
                    s.setLong(4, outputTokens);
                    s.setLong(5, totalTokens);
                    s.setString(6, id);
                    s.executeUpdate();
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not save to conversation " + id + ": " + e.getMessage(), e);
        }
    }

    @Override
    public List<ConversationMessage> last(String id, int limit, List<ConversationMessage.Role> roles) {
        var in = String.join(",", roles.stream().map(r -> "'" + r.name() + "'").toList());
        var newest = run("SELECT seq, role, text, created FROM conversation_message WHERE conversation_id = ? "
                + "AND role IN (" + in + ") ORDER BY seq DESC LIMIT ?", s -> {
            s.setString(1, id);
            s.setInt(2, limit);
            return messages(s);
        });
        return newest.reversed();
    }

    @Override
    public List<ConversationMessage> messages(String id) {
        return run("SELECT seq, role, text, created FROM conversation_message WHERE conversation_id = ? ORDER BY seq", s -> {
            s.setString(1, id);
            return messages(s);
        });
    }

    @Override
    public void update(String id, String title, Boolean archived) {
        run("UPDATE conversation SET title = COALESCE(?, title), archived = COALESCE(?, archived) WHERE id = ?", s -> {
            s.setString(1, title);
            if (archived == null) {
                s.setNull(2, java.sql.Types.BOOLEAN);
            } else {
                s.setBoolean(2, archived);
            }
            s.setString(3, id);
            s.executeUpdate();
            return null;
        });
    }

    @Override
    public void delete(String id) {
        run("DELETE FROM conversation WHERE id = ?", s -> {
            s.setString(1, id);
            s.executeUpdate();
            return null;
        });
    }

    @Override
    public int deleteUpdatedBefore(Instant cutoff) {
        return run("DELETE FROM conversation WHERE updated < ?", s -> {
            s.setTimestamp(1, Timestamp.from(cutoff));
            return s.executeUpdate();
        });
    }

    private static List<ConversationMessage> messages(PreparedStatement s) throws SQLException {
        var out = new ArrayList<ConversationMessage>();
        try (var rs = s.executeQuery()) {
            while (rs.next()) {
                out.add(new ConversationMessage(rs.getLong(1), ConversationMessage.Role.valueOf(rs.getString(2)),
                        rs.getString(3), rs.getTimestamp(4).toInstant()));
            }
        }
        return out;
    }

    private static Conversation conversation(ResultSet rs) throws SQLException {
        return new Conversation(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8).toInstant(), rs.getInt(9),
                rs.getBoolean(10), rs.getLong(11), rs.getLong(12), rs.getLong(13));
    }

    private interface Work<T> {
        T on(PreparedStatement statement) throws SQLException;
    }

    private <T> T run(String sql, Work<T> work) {
        try (Connection c = dataSource.getConnection(); var s = c.prepareStatement(sql)) {
            return work.on(s);
        } catch (SQLException e) {
            throw new IllegalStateException("Conversation store: " + e.getMessage(), e);
        }
    }
}
