package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.application.usecases.flow.ResolveFlowOperationsUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * What each enabled flow may call through the operations gateway: {@code {flowId: ["api/tool"]}}.
 * Read by {@code baton-api-mcp}, with the service token, like every {@code /internal/**} endpoint.
 */
@RestController
@RequestMapping("/internal/flow-operations")
@RequiredArgsConstructor
public class FlowOperationsController {

    final ResolveFlowOperationsUseCase resolveFlowOperations;

    @GetMapping
    public Map<String, List<String>> all() {
        return resolveFlowOperations.handle();
    }
}
