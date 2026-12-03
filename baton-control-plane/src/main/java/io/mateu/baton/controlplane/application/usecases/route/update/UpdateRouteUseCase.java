package io.mateu.baton.controlplane.application.usecases.route.update;

import io.mateu.baton.controlplane.application.out.repository.RouteRepository;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.Guardrails;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.RouteId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateRouteUseCase {

    final RouteRepository repository;

    @Transactional
    public void handle(UpdateRouteCommand command) {
        var route = repository.findById(new RouteId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException("No route with id '" + command.id() + "'"));
        route.update(new Name(command.name()), command.priority(), command.role(), command.tenant(),
                command.locale(), command.routePrefix(), command.channel(), command.targetAgentId(),
                new Guardrails(command.inputGuardrailAgentIds(), command.outputGuardrailAgentIds(),
                        Guardrails.Failure.parse(command.guardrailFailure())),
                new Enabled(command.enabled()));
        repository.save(route);
    }
}
