package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DeleteFlowUseCase {

    final FlowRepository repository;
    final ApplicationEventPublisher events;

    @Transactional
    public void handle(DeleteFlowCommand command) {
        repository.deleteAllById(command.ids().stream().map(FlowId::new).toList());
        events.publishEvent(new FlowsChanged("flows " + command.ids() + " deleted"));
    }
}
