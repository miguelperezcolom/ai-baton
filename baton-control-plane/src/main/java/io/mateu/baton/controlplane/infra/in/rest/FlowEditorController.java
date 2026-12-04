package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.application.usecases.workflow.WorkflowAgentExecutionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * What the flow editor (EventConductor's graph component, embedded in the console) reads from the
 * page's own origin with the console's token. Same shapes as the engine's own endpoints, so the
 * component works unchanged.
 *
 * <p>{@code /api/**} requires the console's admin role (see SecurityConfig).
 */
@RestController
public class FlowEditorController {

    private final ObjectProvider<WorkflowAgentExecutionService> execution;

    public FlowEditorController(ObjectProvider<WorkflowAgentExecutionService> execution) {
        this.execution = execution;
    }

    /** The agents an AGENT step may call: those published for workflows. */
    @GetMapping("/api/workflow-agents")
    public List<WorkflowAgentExecutionService.Metadata> agents() {
        var service = execution.getIfAvailable();
        return service == null ? List.of() : service.catalogue();
    }
}
