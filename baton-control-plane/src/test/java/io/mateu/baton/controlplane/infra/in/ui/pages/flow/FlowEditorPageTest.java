package io.mateu.baton.controlplane.infra.in.ui.pages.flow;

import io.mateu.dtos.RunActionRqDto;
import io.mateu.uidl.interfaces.HttpRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FlowEditorPageTest {

    private static HttpRequest requestWith(Map<String, Object> parameters) {
        var rq = new RunActionRqDto(Map.of(), Map.of(), parameters, null, null, "graphChanged", null, null, null, null);
        return (HttpRequest) Proxy.newProxyInstance(HttpRequest.class.getClassLoader(), new Class<?>[]{HttpRequest.class},
                (proxy, method, args) -> method.getName().equals("runActionRq") ? rq : null);
    }

    @Test
    void reads_the_definition_the_graph_sent_with_value_changed() {
        var request = requestWith(Map.of("event", Map.of("value", "{\"steps\":[]}")));

        assertThat(FlowEditorPage.changedValue(request)).isEqualTo("{\"steps\":[]}");
    }

    @Test
    void ignores_an_event_without_a_value() {
        assertThat(FlowEditorPage.changedValue(requestWith(Map.of("event", Map.of())))).isNull();
        assertThat(FlowEditorPage.changedValue(requestWith(Map.of()))).isNull();
        assertThat(FlowEditorPage.changedValue(null)).isNull();
    }

    @Test
    void the_graph_is_bound_to_state_and_reports_its_changes() {
        var graph = FlowEditorPage.graphElement();

        assertThat(graph.name()).isEqualTo("eventconductor-workflow-graph");
        // Bound, not literal: a literal attribute would not follow a State update.
        assertThat(graph.attributes()).containsEntry("value", "${state.graphValue}")
                .containsEntry("import", "/flows/workflow-graph.js")
                .containsEntry("agent-catalogue-url", "/api/workflow-agents");
        assertThat(graph.on()).containsEntry("value-changed", "graphChanged");
    }
}
