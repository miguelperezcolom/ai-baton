package io.mateu.baton.controlplane.application.usecases.flow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Edits a flow definition step by step, as the editor's actions do. Pure: a definition in, a new
 * definition out.
 */
public final class FlowSteps {

    /** The connection a flow's HTTP_CALL steps reach Baton's operations gateway through. */
    public static final String GATEWAY_CONNECTION = "baton";

    private FlowSteps() {
    }

    /**
     * A catalogued API operation as a step: an {@code HTTP_CALL} through the gateway, the
     * operation's arguments as a body template over same-named variables, and the API's answer
     * (the gateway's {@code body.body}) in {@code outputVariable}.
     */
    public static Map<String, Object> apiOperationStep(String stepId, String name, String apiId,
                                                       String toolName, List<String> arguments,
                                                       String outputVariable) {
        var body = new LinkedHashMap<String, Object>();
        for (var argument : arguments) {
            body.put(argument, "${" + argument + "}");
        }
        var http = new LinkedHashMap<String, Object>();
        http.put("connection", GATEWAY_CONNECTION);
        http.put("method", "POST");
        http.put("path", "/ops/" + apiId + "/" + toolName);
        http.put("body", body);
        if (outputVariable != null && !outputVariable.isBlank()) {
            http.put("output", Map.of(outputVariable, "body.body"));
        }
        var step = new LinkedHashMap<String, Object>();
        step.put("id", stepId);
        step.put("type", "HTTP_CALL");
        step.put("name", name);
        step.put("http", http);
        return step;
    }

    /**
     * {@code definition} with {@code step} inserted after {@code afterStepId}: the new step runs
     * when that one completes, and the steps that ran right after it (by {@code preconditionStepId}
     * or {@code preconditionStepIds}) now run after the new one — inserted in the line, like a node
     * dropped on an arrow. Guarded branches ({@code preconditions} with expressions) keep pointing at
     * their CHOICE. Without {@code afterStepId} it goes after the START step, or first.
     *
     * <p>The step's id is made unique if it is taken ({@code create-ticket-2}).
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> insertAfter(Map<String, Object> definition, String afterStepId,
                                                  Map<String, Object> step) {
        var result = new LinkedHashMap<>(definition);
        var steps = new ArrayList<Map<String, Object>>();
        if (definition.get("steps") instanceof List<?> list) {
            for (var s : list) {
                if (s instanceof Map<?, ?> m) {
                    steps.add(new LinkedHashMap<>((Map<String, Object>) m));
                }
            }
        }
        var ids = steps.stream().map(s -> String.valueOf(s.get("id"))).toList();
        var after = afterStepId != null && !afterStepId.isBlank() ? afterStepId
                : steps.stream().filter(s -> "START".equals(s.get("type"))).map(s -> String.valueOf(s.get("id")))
                        .findFirst().orElse(null);
        if (after != null && !ids.contains(after)) {
            throw new IllegalArgumentException("There is no step '" + after + "' in this definition");
        }
        var newStep = new LinkedHashMap<>(step);
        var id = String.valueOf(step.get("id"));
        var candidate = id;
        for (int n = 2; ids.contains(candidate); n++) {
            candidate = id + "-" + n;
        }
        final var unique = candidate;
        newStep.put("id", unique);
        newStep.remove("preconditionStepIds");
        if (after != null) {
            newStep.put("preconditionStepId", after);
            for (var s : steps) {
                if (Objects.equals(after, s.get("preconditionStepId"))) {
                    s.put("preconditionStepId", unique);
                }
                if (s.get("preconditionStepIds") instanceof List<?> many && many.contains(after)) {
                    var rewired = new ArrayList<Object>(many);
                    rewired.replaceAll(p -> Objects.equals(after, p) ? unique : p);
                    s.put("preconditionStepIds", rewired);
                }
            }
        }
        var position = after == null ? 0 : ids.indexOf(after) + 1;
        steps.add(position, newStep);
        result.put("steps", steps);
        return result;
    }

    /** A step id from a tool name: lowercase, dashes. */
    public static String stepIdOf(String toolName) {
        var id = toolName == null ? "" : toolName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        return id.isEmpty() ? "call" : id;
    }
}
