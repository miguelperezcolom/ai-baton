package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * For the operations gateway: each enabled flow and the operations ({@code api/tool}) it may call,
 * which are those its saved definition calls (see {@link FlowOperations}). A disabled or deleted
 * flow is absent, so its processes can call nothing.
 */
@Service
@RequiredArgsConstructor
public class ResolveFlowOperationsUseCase {

    final FlowRepository repository;

    @Transactional(readOnly = true)
    public Map<String, List<String>> handle() {
        var grants = new TreeMap<String, List<String>>();
        for (var flow : repository.findAll()) {
            if (flow.isUsable()) {
                grants.put(flow.getId().value(), List.copyOf(FlowOperations.ofJson(flow.getDefinition())));
            }
        }
        return grants;
    }

}
