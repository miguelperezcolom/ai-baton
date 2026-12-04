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
import io.mateu.uidl.annotations.Multiline;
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

    @Section("Definition (YAML)")
    @Multiline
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
    @Action
    public Object saveAndPublish(HttpRequest request) {
        var flow = selected();
        try {
            updateFlow.handle(new UpdateFlowCommand(flow.id(), flow.name(), flow.description(), definition,
                    flow.enabled()));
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

    private FlowDto selected() {
        if (flowId == null || flowId.isBlank()) {
            throw new IllegalArgumentException("Choose a flow first");
        }
        return flows.getById(flowId).orElseThrow(() -> new IllegalArgumentException("No flow '" + flowId + "'"));
    }

    @Override
    public List<Option> options(String fieldName, HttpRequest request) {
        if ("flowId".equals(fieldName)) {
            return flows.all().stream()
                    .sorted(Comparator.comparing(FlowDto::name, String.CASE_INSENSITIVE_ORDER))
                    .map(f -> new Option(f.id(), f.name() + " (" + f.id() + ")"))
                    .toList();
        }
        return List.of();
    }
}
