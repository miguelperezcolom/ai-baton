package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateFlowUseCase {

    final FlowRepository repository;
    final FlowDefinitions definitions;
    final ApplicationEventPublisher events;

    @Transactional
    public void handle(UpdateFlowCommand command) {
        var flow = repository.findById(new FlowId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException("No flow with id '" + command.id() + "'"));
        var name = new Name(command.name());
        flow.update(name, command.description(),
                definitions.normalize(flow.getId().value(), name.value(), command.definition()),
                new Enabled(command.enabled()));
        repository.save(flow);
        events.publishEvent(new FlowsChanged("flow " + command.id() + " updated"));
    }
}
