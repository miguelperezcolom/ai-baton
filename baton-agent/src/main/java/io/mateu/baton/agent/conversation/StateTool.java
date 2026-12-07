package io.mateu.baton.agent.conversation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.agent.ToolProgressListener;
import io.mateu.baton.commons.state.StateDefinition;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * {@code update_state}: the one tool through which the model changes its agent's state. Its input
 * schema is the declaration's (every field optional, {@code null} clears one); a refused update
 * answers the model why, and changes nothing. After a change it answers the whole new state.
 *
 * <p>The current state is not a tool: it is in the system prompt every turn ({@link #prompt}).
 */
public final class StateTool implements ToolCallback {

    public static final String NAME = "update_state";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AgentStates states;
    private final Conversation conversation;
    private final StateDefinition definition;
    private final ToolProgressListener progress;
    private final Consumer<AgentStates.Snapshot> changed;
    private final ToolDefinition tool;

    /** @param changed told of every applied change, with the new state (the stream sends it on) */
    public StateTool(AgentStates states, Conversation conversation, StateDefinition definition,
                     ToolProgressListener progress, Consumer<AgentStates.Snapshot> changed) {
        this.states = states;
        this.conversation = conversation;
        this.definition = definition;
        this.progress = progress;
        this.changed = changed;
        String schema;
        try {
            schema = JSON.writeValueAsString(definition.updateSchema());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        this.tool = DefaultToolDefinition.builder()
                .name(NAME)
                .description("Records what you learn in this conversation in your state, the fields listed in the "
                        + "system prompt under \"Your state\". Call it as soon as the user gives or changes one of "
                        + "them; pass only the fields that change, null to clear one. It answers the whole state.")
                .inputSchema(schema)
                .build();
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return tool;
    }

    @Override
    public String call(String toolInput) {
        return call(toolInput, null);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        long started = System.nanoTime();
        ToolProgressListener.started(progress, NAME, "state", "state");
        Map<String, Object> requested;
        try {
            requested = toolInput == null || toolInput.isBlank() ? Map.of()
                    : JSON.readValue(toolInput, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            ToolProgressListener.ended(progress, NAME, "state", "state", started, "not JSON");
            return answer(Map.of("error", "The arguments are not a JSON object of fields: nothing was changed."));
        }
        AgentStates.Applied applied;
        try {
            applied = states.apply(conversation, definition, requested);
        } catch (RuntimeException e) {
            ToolProgressListener.ended(progress, NAME, "state", "state", started, String.valueOf(e.getMessage()));
            return answer(Map.of("error", "The state could not be saved; nothing was changed. Go on without it."));
        }
        if (!applied.valid()) {
            ToolProgressListener.ended(progress, NAME, "state", "state", started, "refused");
            var out = new LinkedHashMap<String, Object>();
            out.put("error", "Nothing was changed: fix these and call it again, or ask the user.");
            out.put("problems", applied.errors());
            out.put("state", applied.state().all(definition));
            return answer(out);
        }
        ToolProgressListener.ended(progress, NAME, "state", "state", started, null);
        if (!applied.changes().isEmpty() && changed != null) {
            try {
                changed.accept(applied.state());
            } catch (RuntimeException ignored) {
                // telling the panel is never worth failing the update for
            }
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("saved", applied.changes().stream().map(AgentStates.Change::field).toList());
        out.put("state", applied.state().all(definition));
        return answer(out);
    }

    /** The system prompt's block: the fields, and what they hold now. */
    public static String prompt(StateDefinition definition, AgentStates.Snapshot state) {
        var sb = new StringBuilder("## Your state\n")
                .append("You keep these fields while you talk with the user. Record each one with the ")
                .append(NAME).append(" tool as soon as the user gives or changes it; never ask again for ")
                .append("what is already here. Fields marked (user) are kept for this user across conversations.\n\n");
        var values = state.all(definition);
        for (var f : definition.fields()) {
            sb.append("- ").append(f.name()).append(" (").append(type(f))
                    .append(f.scope() == StateDefinition.Scope.USER ? ", user" : "").append(")");
            if (f.description() != null) {
                sb.append(": ").append(f.description());
            }
            sb.append(" = ");
            try {
                sb.append(values.containsKey(f.name()) ? JSON.writeValueAsString(values.get(f.name())) : "(not set)");
            } catch (Exception e) {
                sb.append("(unreadable)");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String type(StateDefinition.Field f) {
        var t = f.type().name().toLowerCase();
        if (f.type() == StateDefinition.Type.LIST) {
            t = "list of " + f.items().name().toLowerCase();
        }
        if (!f.values().isEmpty()) {
            t += " " + f.values();
        }
        if (f.min() != null || f.max() != null) {
            t += " " + (f.min() == null ? "" : plain(f.min())) + ".." + (f.max() == null ? "" : plain(f.max()));
        }
        return t;
    }

    private static String plain(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static String answer(Map<String, Object> m) {
        try {
            return JSON.writeValueAsString(m);
        } catch (Exception e) {
            return "{\"error\":\"unreadable\"}";
        }
    }
}
