package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import io.mateu.baton.controlplane.domain.aggregates.flow.Flow;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateFlowUseCase {

    final FlowRepository repository;
    final FlowDefinitions definitions;
    final ApplicationEventPublisher events;

    @Transactional
    public String handle(CreateFlowCommand command) {
        var id = new FlowId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException("A flow with id '" + command.id() + "' already exists");
        }
        var name = new Name(command.name());
        repository.save(Flow.of(id, name, command.description(),
                definitions.normalize(id.value(), name.value(), command.definition())));
        events.publishEvent(new FlowsChanged("flow " + id + " created"));
        return id.value();
    }
}
