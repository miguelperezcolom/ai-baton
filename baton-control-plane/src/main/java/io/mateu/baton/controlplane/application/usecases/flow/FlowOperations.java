package io.mateu.baton.controlplane.application.usecases.flow;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The catalogued operations a flow may call: exactly those its own definition calls through
 * Baton's operations gateway, and nothing else.
 *
 * <p>Every step that uses the gateway connection ({@link FlowSteps#GATEWAY_CONNECTION}) must name
 * its operation literally, {@code /ops/{api}/{tool}}, so the set can be read from the definition
 * when it is saved. A path built from variables could reach any operation at run time and is
 * refused.
 *
 * <p>When a flow is published, every one of those steps is stamped with the header
 * {@value #FLOW_HEADER} carrying the flow's id, overwriting whatever the author put there. The
 * gateway reads it and lets the call through only if the operation is one of that flow's (see
 * the {@code /internal/flow-operations} endpoint). So a flow cannot call an operation it did not
 * declare, and disabling or deleting a flow cuts its running processes off from the APIs at once.
 */
public final class FlowOperations {

    public static final String FLOW_HEADER = "X-Baton-Flow";

    private static final Pattern OPERATION_PATH =
            Pattern.compile("^/ops/([A-Za-z0-9][A-Za-z0-9._-]*)/([A-Za-z0-9][A-Za-z0-9._-]*)$");

    private FlowOperations() {
    }

    /**
     * The operations ({@code api/tool}) {@code definition} calls through the gateway.
     *
     * @throws IllegalArgumentException when a gateway step's path is not a literal operation path
     */
    public static Set<String> of(Map<String, Object> definition) {
        var operations = new TreeSet<String>();
        visit(definition, http -> {
            var path = http.get("path");
            var matcher = path instanceof String text ? OPERATION_PATH.matcher(text) : null;
            if (matcher == null || !matcher.matches()) {
                throw new IllegalArgumentException("A step through the '" + FlowSteps.GATEWAY_CONNECTION
                        + "' connection must name its operation literally, as /ops/{api}/{tool}; found "
                        + (path == null ? "no path" : "'" + path + "'"));
            }
            operations.add(matcher.group(1) + "/" + matcher.group(2));
        });
        return operations;
    }

    /** {@link #of} over stored JSON; an unreadable definition calls nothing. */
    public static Set<String> ofJson(String json) {
        try {
            return of(FlowDefinitions.read(json));
        } catch (IllegalArgumentException e) {
            return Set.of();
        }
    }

    /** {@code definition} with every gateway step carrying the flow's id in {@value #FLOW_HEADER}. */
    @SuppressWarnings("unchecked")
    public static void stamp(Map<String, Object> definition, String flowId) {
        visit(definition, http -> {
            var headers = new LinkedHashMap<String, Object>();
            if (http.get("headers") instanceof Map<?, ?> existing) {
                ((Map<String, Object>) existing).forEach((name, value) -> {
                    if (!FLOW_HEADER.equalsIgnoreCase(name)) {
                        headers.put(name, value);
                    }
                });
            }
            headers.put(FLOW_HEADER, flowId);
            http.put("headers", headers);
        });
    }

    /** Every {@code http} block that goes through the gateway connection, wherever it is nested. */
    @SuppressWarnings("unchecked")
    private static void visit(Object node, java.util.function.Consumer<Map<String, Object>> gatewayCall) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("http") instanceof Map<?, ?> http
                    && FlowSteps.GATEWAY_CONNECTION.equals(http.get("connection"))) {
                gatewayCall.accept((Map<String, Object>) http);
            }
            for (var value : List.copyOf(map.values())) {
                visit(value, gatewayCall);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                visit(item, gatewayCall);
            }
        }
    }
}
