package io.mateu.baton.controlplane.application.usecases.flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowDefinitionsTest {

    private final FlowDefinitions definitions = new FlowDefinitions();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void a_new_flow_starts_from_a_start_and_an_end_that_the_engine_accepts() throws Exception {
        var normalized = json.readTree(definitions.normalize("ticket-intake", "Ticket intake", ""));

        assertThat(normalized.path("id").asText()).isEqualTo("ticket-intake");
        assertThat(normalized.path("name").asText()).isEqualTo("Ticket intake");
        assertThat(normalized.path("steps")).hasSize(2);
        assertThat(normalized.path("steps").get(1).path("preconditionStepId").asText()).isEqualTo("start");
    }

    @Test
    void accepts_yaml_and_the_flow_id_and_name_win_over_the_definitions_own() throws Exception {
        var yaml = """
                $schema: https://example.org/schema.json
                id: something-else
                name: Another name
                triggers:
                  - destination: webhooks
                    type: ticket.created
                steps:
                  - id: start
                    type: START
                    name: Ticket received
                  - id: call
                    type: HTTP_CALL
                    name: Create the ticket
                    preconditionStepId: start
                    http:
                      connection: baton
                      method: POST
                      path: /ops/tickets/create_ticket
                      body: { subject: "${subject}" }
                  - id: end
                    type: END
                    name: Done
                    preconditionStepId: call
                """;

        var normalized = json.readTree(definitions.normalize("ticket-intake", "Ticket intake", yaml));

        assertThat(normalized.path("id").asText()).isEqualTo("ticket-intake");
        assertThat(normalized.path("name").asText()).isEqualTo("Ticket intake");
        assertThat(normalized.has("$schema")).isFalse();
        assertThat(normalized.path("triggers").get(0).path("type").asText()).isEqualTo("ticket.created");
        assertThat(normalized.path("steps").get(1).path("http").path("connection").asText()).isEqualTo("baton");
    }

    @Test
    void refuses_what_the_engine_would_refuse_and_says_why() {
        assertThatThrownBy(() -> definitions.normalize("f", "F", """
                steps:
                  - id: start
                    type: TELEPORT
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a valid EventConductor workflow");
        assertThatThrownBy(() -> definitions.normalize("f", "F", "unknownTopLevelField: 1\nsteps: []"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknownTopLevelField");
        assertThatThrownBy(() -> definitions.normalize("f", "F", "- just\n- a list"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> definitions.normalize("f", "F", "steps: [unclosed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("neither valid YAML nor JSON");
    }

    @Test
    void publishes_as_yaml_that_reads_back_to_the_same_definition() throws Exception {
        var stored = definitions.normalize("f", "F", "");

        var yaml = definitions.toYaml(stored);

        assertThat(yaml).startsWith("# Published by Baton");
        assertThat(yaml).contains("id: f").contains("type: START");
        assertThat(json.readTree(definitions.normalize("f", "F", yaml))).isEqualTo(json.readTree(stored));
    }
}
