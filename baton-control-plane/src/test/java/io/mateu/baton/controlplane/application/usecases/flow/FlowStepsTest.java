package io.mateu.baton.controlplane.application.usecases.flow;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowStepsTest {

    private final FlowDefinitions definitions = new FlowDefinitions();

    private static Map<String, Object> step(String id, String type, String after) {
        return after == null ? Map.of("id", id, "type", type, "name", id)
                : Map.of("id", id, "type", type, "name", id, "preconditionStepId", after);
    }

    private static Map<String, Object> definition(Map<?, ?>... steps) {
        return Map.of("name", "F", "steps", List.of(steps));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> steps(Map<String, Object> definition) {
        return (List<Map<String, Object>>) definition.get("steps");
    }

    @Test
    void an_api_operation_is_an_http_call_through_the_gateway_with_its_arguments_as_a_template() {
        var step = FlowSteps.apiOperationStep("create-ticket", "Create a ticket", "helpdesk", "create_ticket",
                List.of("subject", "body"), "ticket");

        assertThat(step).containsEntry("type", "HTTP_CALL");
        @SuppressWarnings("unchecked") var http = (Map<String, Object>) step.get("http");
        assertThat(http).containsEntry("connection", "baton").containsEntry("method", "POST")
                .containsEntry("path", "/ops/helpdesk/create_ticket");
        assertThat(http.get("body")).isEqualTo(Map.of("subject", "${subject}", "body", "${body}"));
        // The gateway answers {ok, status, body}; the API's own answer is body.body.
        assertThat(http.get("output")).isEqualTo(Map.of("ticket", "body.body"));
    }

    @Test
    void is_inserted_in_the_line_after_the_chosen_step() {
        var updated = FlowSteps.insertAfter(definition(step("start", "START", null), step("end", "END", "start")),
                "start", FlowSteps.apiOperationStep("call", "Call", "a", "t", List.of(), "out"));

        assertThat(steps(updated)).extracting(s -> s.get("id")).containsExactly("start", "call", "end");
        assertThat(steps(updated).get(1)).containsEntry("preconditionStepId", "start");
        assertThat(steps(updated).get(2)).containsEntry("preconditionStepId", "call");
    }

    @Test
    void rewires_joins_but_leaves_guarded_branches_on_their_choice() {
        var choice = Map.of("id", "route", "type", "CHOICE", "name", "route", "preconditionStepId", "start");
        var guarded = Map.of("id", "urgent", "type", "END", "name", "urgent",
                "preconditions", List.of(Map.of("stepId", "route", "expression", "x == 1")));
        var join = Map.of("id", "join", "type", "JOIN", "name", "join", "preconditionStepIds", List.of("route", "other"));

        var updated = FlowSteps.insertAfter(definition(step("start", "START", null), choice, guarded, join),
                "route", Map.of("id", "call", "type", "HTTP_CALL", "name", "call"));

        var byId = steps(updated).stream().collect(java.util.stream.Collectors.toMap(s -> s.get("id"), s -> s));
        assertThat(byId.get("join").get("preconditionStepIds")).isEqualTo(List.of("call", "other"));
        assertThat(byId.get("urgent").get("preconditions")).isEqualTo(guarded.get("preconditions"));
    }

    @Test
    void without_a_step_goes_after_the_start_and_takes_a_free_id() {
        var updated = FlowSteps.insertAfter(
                definition(step("start", "START", null), step("call", "HTTP_CALL", "start"), step("end", "END", "call")),
                null, Map.of("id", "call", "type", "HTTP_CALL", "name", "again"));

        assertThat(steps(updated).get(1)).containsEntry("id", "call-2").containsEntry("preconditionStepId", "start");
        assertThat(steps(updated).get(2)).containsEntry("preconditionStepId", "call-2");
    }

    @Test
    void refuses_a_step_that_is_not_there() {
        assertThatThrownBy(() -> FlowSteps.insertAfter(definition(step("start", "START", null)), "nope",
                Map.of("id", "x", "type", "HTTP_CALL", "name", "x")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void the_result_is_a_definition_the_engine_accepts() {
        var updated = FlowSteps.insertAfter(
                FlowDefinitions.read(definitions.normalize("f", "F", "")), "start",
                FlowSteps.apiOperationStep("get-booking", "Read the booking", "bookings", "get_booking",
                        List.of("id"), "booking"));

        var json = FlowDefinitions.write(updated);
        assertThat(definitions.normalize("f", "F", json)).contains("/ops/bookings/get_booking");
        // Steps keep reading id, type, name first.
        assertThat(json.indexOf("\"type\" : \"HTTP_CALL\"")).isLessThan(json.indexOf("\"http\""));
    }

    @Test
    void step_ids_come_from_tool_names() {
        assertThat(FlowSteps.stepIdOf("create_Ticket v2")).isEqualTo("create-ticket-v2");
        assertThat(FlowSteps.stepIdOf("__")).isEqualTo("call");
    }
}
