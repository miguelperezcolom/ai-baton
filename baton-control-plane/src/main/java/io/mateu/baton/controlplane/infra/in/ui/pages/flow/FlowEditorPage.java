package io.mateu.baton.controlplane.infra.in.ui.pages.flow;

import io.mateu.baton.controlplane.application.out.query.FlowQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.FlowDto;
import io.mateu.baton.controlplane.application.usecases.flow.FlowDefinitions;
import io.mateu.baton.controlplane.application.usecases.flow.UpdateFlowCommand;
import io.mateu.baton.controlplane.application.usecases.flow.UpdateFlowUseCase;
import io.mateu.uidl.annotations.Action;
import io.mateu.uidl.annotations.Colspan;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.Hidden;
import io.mateu.uidl.annotations.Label;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.annotations.Stereotype;
import io.mateu.uidl.annotations.Title;
import io.mateu.uidl.annotations.Toolbar;
import io.mateu.uidl.data.Element;
import io.mateu.uidl.data.FieldStereotype;
import io.mateu.uidl.data.Message;
import io.mateu.uidl.data.Option;
import io.mateu.uidl.data.State;
import io.mateu.uidl.interfaces.HttpRequest;
import io.mateu.uidl.interfaces.OptionsSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The visual editor of a flow: EventConductor's own graph component, editable, over the flow's
 * definition.
 *
 * <p>One source of truth in the form: the YAML. Every change made in the graph is sent here
 * ({@code value-changed}) and becomes the YAML; a change typed in the YAML is drawn with "Redraw".
 * "Save and publish" saves the YAML (checked against the engine's schema) and publishes it.
 *
 * <p>The graph's {@code value} is bound to {@code ${state.graphValue}} rather than written as a
 * literal: an element's literal attributes are sent once, with the page's structure, and a State
 * update would not move them. The component itself is served by this application at
 * {@code /flows/workflow-graph.js} (taken at build time from the engine's released jar) and reads
 * the agents an AGENT step may call from {@code /api/workflow-agents}, on this origin.
 */
@Service
@Scope("prototype")
@RequiredArgsConstructor
@Title("Flow editor")
public class FlowEditorPage implements OptionsSupplier {

    static final String GRAPH_TAG = "eventconductor-workflow-graph";
    static final String GRAPH_MODULE = "/flows/workflow-graph.js";

    final FlowQueryService flows;
    final FlowDefinitions definitions;
    final UpdateFlowUseCase updateFlow;
    final io.mateu.baton.controlplane.application.usecases.flow.ApiOperationNodes apiOperations;
    final io.mateu.baton.controlplane.application.out.flows.FlowRunner runner;
    final io.mateu.baton.controlplane.application.usecases.flow.RunFlowUseCase runFlow;

    @Section("Flow")
    @Stereotype(FieldStereotype.select)
    @Help("Choose a flow and load it. Create flows in Flows.")
    String flowId;

    @ReadOnly
    String publication;

    @Label("")
    @Colspan(2)
    Element graph = graphElement();

    /** What the graph draws: the definition as JSON. Kept in state so a State update redraws it. */
    @Hidden
    String graphValue = "{\"name\":\"\",\"steps\":[]}";

    @Section("Add an API operation")
    @Stereotype(FieldStereotype.select)
    @Help("An exposed operation of a catalogued API (APIs as MCP). It is added as an HTTP_CALL step "
            + "through Baton's operations gateway, which adds the API's credential.")
    String apiOperation;

    @Stereotype(FieldStereotype.select)
    @Help("The step it runs after. The steps that ran after that one now run after the new step. "
            + "Empty: after the start.")
    String afterStepId;

    @Help("The process variable that receives the API's answer (its JSON).")
    String outputVariable;

    @Section("Run")
    @Help("Optional. A run that already has this business key is shown instead of starting another.")
    String runBusinessKey;

    @Stereotype(FieldStereotype.textarea)
    @Help("The run's variables, as a YAML or JSON object (for example  ticketId: T-1). Empty: none.")
    String runVariables;

    @ReadOnly
    @Stereotype(FieldStereotype.markdown)
    @Colspan(2)
    String runs;

    @Section("Definition (YAML)")
    @Stereotype(FieldStereotype.textarea)
    @Colspan(2)
    @Help("The definition the graph edits. Edits in the graph land here; after typing here, press "
            + "Redraw. Saving checks it against EventConductor's schema.")
    String definition;

    static Element graphElement() {
        return Element.builder()
                .name(GRAPH_TAG)
                .attributes(Map.of(
                        "import", GRAPH_MODULE,
                        "value", "${state.graphValue}",
                        "agent-catalogue-url", "/api/workflow-agents"))
                .on(Map.of("value-changed", "graphChanged"))
                .content("")
                .style("display: block; width: 100%; height: 62vh; min-height: 440px;")
                .build();
    }

    @Toolbar
    @Action(idempotent = true)
    public Object load(HttpRequest request) {
        var flow = selected();
        definition = definitions.toEditableYaml(flow.definition());
        graphValue = flow.definition();
        publication = FlowViewModel.publicationOf(flow);
        return new State(this);
    }

    @Toolbar
    @Action(idempotent = true)
    public Object redraw(HttpRequest request) {
        graphValue = definitions.draftJson(definition);
        return new State(this);
    }

    /** The graph changed: what it now holds becomes the YAML. Not a save. */
    @Action(idempotent = true)
    public Object graphChanged(HttpRequest request) {
        var json = changedValue(request);
        if (json != null && !json.isBlank()) {
            graphValue = json;
            definition = definitions.toEditableYaml(json);
        }
        return new State(this);
    }

    @Toolbar
    @Action(idempotent = true)
    public Object addApiOperation(HttpRequest request) {
        if (apiOperation == null || apiOperation.isBlank()) {
            throw new IllegalArgumentException("Choose an API operation first");
        }
        var current = FlowDefinitions.read(working());
        var step = apiOperations.step(apiOperation, outputVariable);
        var updated = io.mateu.baton.controlplane.application.usecases.flow.FlowSteps.insertAfter(
                current, afterStepId, step);
        graphValue = FlowDefinitions.write(updated);
        definition = definitions.toEditableYaml(graphValue);
        return List.of(new Message("Step added. Fill in its body with the values to send, then save."),
                new State(this));
    }

    @Toolbar
    @Action
    public Object saveAndPublish(HttpRequest request) {
        var flow = selected();
        try {
            updateFlow.handle(new UpdateFlowCommand(flow.id(), flow.name(), flow.description(),
                    definition == null || definition.isBlank() ? graphValue : definition, flow.enabled()));
        } catch (IllegalArgumentException e) {
            // Said in the page: a definition the engine would refuse is the author's to fix, and
            // the generic "something went wrong" would hide what to fix.
            return List.of(Message.builder().variant(io.mateu.uidl.data.NotificationVariant.error)
                    .title("Not saved").text(e.getMessage()).duration(15000).build());
        }
        var saved = selected();
        definition = definitions.toEditableYaml(saved.definition());
        graphValue = saved.definition();
        publication = FlowViewModel.publicationOf(saved);
        var failed = saved.enabled() && saved.publishError() != null && !saved.publishError().isBlank();
        return List.of(new Message(failed ? "Saved, but not published: " + saved.publishError()
                : saved.enabled() ? "Saved and published." : "Saved. The flow is disabled, so it is not published."),
                new State(this));
    }

    /** Starts a run of the published flow in the engine (the saved version, not this draft). */
    @Toolbar
    @Action
    public Object runNow(HttpRequest request) {
        var flow = selected();
        if (!flow.enabled() || flow.publishedRevision() == null) {
            throw new IllegalArgumentException("Only a published, enabled flow can run: save and publish it first");
        }
        var run = runFlow.handle(flow.id(), runBusinessKey, variablesOf(runVariables), startedBy(request));
        runs = runsOf(flow.id());
        return List.of(new Message(run.id() == null ? "The engine held the start back (its start policy)."
                : "Run " + run.id() + " is " + run.status() + "."), new State(this));
    }

    @Toolbar
    @Action(idempotent = true)
    public Object recentRuns(HttpRequest request) {
        runs = runsOf(selected().id());
        return new State(this);
    }

    private String runsOf(String flowId) {
        if (!runner.available()) {
            return "_No EventConductor is configured, so flows are published but not run from here._";
        }
        var recent = runFlow.recent(flowId, 10);
        var table = new StringBuilder();
        if (recent.isEmpty()) {
            table.append("_No runs yet._\n");
        } else {
            table.append("| Run | Business key | Status | Progress | Started | Started by | Finished |\n"
                    + "|---|---|---|---|---|---|---|\n");
            for (var recentRun : recent) {
                var r = recentRun.run();
                table.append("| `").append(r.id()).append("` | ").append(cell(r.businessKey())).append(" | **")
                        .append(cell(r.status())).append("** | ").append(r.completionPercentage()).append("% | ")
                        .append(when(r.created())).append(" | ")
                        .append(recentRun.startedBy() == null ? "_not from Baton_" : cell(recentRun.startedBy()))
                        .append(" | ").append(when(r.finished())).append(" |\n");
            }
        }
        var console = runner.consoleUrl();
        if (console != null && !console.isBlank()) {
            table.append("\n[Open EventConductor's console](").append(console)
                    .append(") for each run's steps, variables and log.\n");
        }
        return table.toString();
    }

    /** The signed-in person: the console's token, as Spring Security read it (preferred_username). */
    static String startedBy(HttpRequest request) {
        var principal = request == null ? null : request.getUserPrincipal();
        if (principal != null && principal.getName() != null && !principal.getName().isBlank()) {
            return principal.getName();
        }
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || !authentication.isAuthenticated() ? null : authentication.getName();
    }

    static String cell(String value) {
        return value == null ? "" : value.replace("|", "\\|");
    }

    /** An engine timestamp ({@code 2026-12-04T15:19:54.123}) as {@code 2026-12-04 15:19:54}. */
    static String when(String timestamp) {
        return timestamp == null ? "" : cell(timestamp.replaceFirst("^(\\d{4}-\\d{2}-\\d{2})T", "$1 ")
                .replaceFirst("\\.\\d+$", ""));
    }

    /** A YAML or JSON object, as the run's variables. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> variablesOf(String text) {
        if (text == null || text.isBlank()) {
            return Map.of();
        }
        try {
            var value = new com.fasterxml.jackson.dataformat.yaml.YAMLMapper().readValue(text, Object.class);
            if (value instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("The run's variables are not valid YAML or JSON: " + e.getMessage());
        }
        throw new IllegalArgumentException("The run's variables must be an object (name: value), not a list or a value");
    }

    /** The JSON the graph sent with {@code value-changed}: its event's {@code detail.value}. */
    static String changedValue(HttpRequest request) {
        var rq = request == null ? null : request.runActionRq();
        var parameters = rq == null ? null : rq.parameters();
        var event = parameters == null ? null : parameters.get("event");
        if (event instanceof Map<?, ?> detail && detail.get("value") instanceof String value) {
            return value;
        }
        return null;
    }

    /**
     * The definition being edited: the YAML when there is one, else what the graph holds (both are
     * kept equal by graphChanged and Redraw; the graph's copy is the one always in state).
     */
    private String working() {
        return definition == null || definition.isBlank() ? graphValue : definitions.draftJson(definition);
    }

    private String safeDraft() {
        try {
            return working();
        } catch (IllegalArgumentException e) {
            return "{}";
        }
    }

    private FlowDto selected() {
        if (flowId == null || flowId.isBlank()) {
            throw new IllegalArgumentException("Choose a flow first");
        }
        return flows.getById(flowId).orElseThrow(() -> new IllegalArgumentException("No flow '" + flowId + "'"));
    }

    @Override
    public List<Option> options(String fieldName, HttpRequest request) {
        if ("apiOperation".equals(fieldName)) {
            return apiOperations.available().stream()
                    .map(n -> new Option(n.key(), n.apiName() + " · " + n.toolName()))
                    .toList();
        }
        if ("afterStepId".equals(fieldName)) {
            var steps = FlowDefinitions.read(safeDraft()).get("steps");
            return steps instanceof List<?> list ? list.stream()
                    .filter(s -> s instanceof Map<?, ?>)
                    .map(s -> (Map<?, ?>) s)
                    .filter(s -> s.get("id") != null && !"END".equals(s.get("type")))
                    .map(s -> new Option(String.valueOf(s.get("id")),
                            s.get("id") + (s.get("name") == null ? "" : " — " + s.get("name"))))
                    .toList() : List.of();
        }
        if ("flowId".equals(fieldName)) {
            return flows.all().stream()
                    .sorted(Comparator.comparing(FlowDto::name, String.CASE_INSENSITIVE_ORDER))
                    .map(f -> new Option(f.id(), f.name() + " (" + f.id() + ")"))
                    .toList();
        }
        return List.of();
    }
}
