package io.mateu.baton.controlplane.application.usecases.flow;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowOperationsTest {

    private final FlowDefinitions definitions = new FlowDefinitions();

    private static final String TWO_CALLS = """
            steps:
              - {id: start, type: START, name: Start}
              - id: read
                type: HTTP_CALL
                name: Read
                preconditionStepId: start
                http: {connection: baton, method: POST, path: /ops/bookings/get_booking, body: {id: "${id}"}}
              - id: ticket
                type: HTTP_CALL
                name: Ticket
                preconditionStepId: read
                http: {connection: baton, method: POST, path: /ops/helpdesk/create_ticket, headers: {X-Baton-Flow: someone-else, X-Trace: t}}
              - id: other
                type: HTTP_CALL
                name: Elsewhere
                preconditionStepId: ticket
                http: {connection: crm, method: GET, path: "/customers/${id}"}
              - {id: end, type: END, name: Done, preconditionStepId: other}
            """;

    @Test
    void reads_the_operations_a_definition_calls_through_the_gateway() {
        var json = definitions.normalize("f", "F", TWO_CALLS);

        assertThat(FlowOperations.ofJson(json)).containsExactly("bookings/get_booking", "helpdesk/create_ticket");
    }

    @Test
    void refuses_a_gateway_path_built_from_variables() {
        var dynamic = TWO_CALLS.replace("path: /ops/bookings/get_booking", "path: \"/ops/${api}/${tool}\"");

        assertThatThrownBy(() -> definitions.normalize("f", "F", dynamic))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/ops/{api}/{tool}");
    }

    @Test
    void stamps_every_gateway_step_with_the_flow_id_when_published() {
        var yaml = definitions.toYaml(definitions.normalize("my-flow", "F", TWO_CALLS));
        var published = FlowDefinitions.read(yaml.substring(yaml.indexOf('\n') + 1));

        @SuppressWarnings("unchecked")
        var steps = (List<Map<String, Object>>) published.get("steps");
        assertThat(http(steps, "read").get("headers")).isEqualTo(Map.of("X-Baton-Flow", "my-flow"));
        // The author's own value is replaced, other headers are kept.
        assertThat(http(steps, "ticket").get("headers"))
                .isEqualTo(Map.of("X-Trace", "t", "X-Baton-Flow", "my-flow"));
        assertThat(http(steps, "other")).doesNotContainKey("headers");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> http(List<Map<String, Object>> steps, String id) {
        return (Map<String, Object>) steps.stream().filter(s -> id.equals(s.get("id"))).findFirst().orElseThrow().get("http");
    }
}
