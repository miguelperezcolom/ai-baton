package io.mateu.baton.controlplane.application.usecases.route.create;

import io.mateu.baton.controlplane.application.out.repository.RouteRepository;
import io.mateu.baton.controlplane.domain.aggregates.route.Route;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.Guardrails;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.RouteId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateRouteUseCase {

    final RouteRepository repository;

    @Transactional
    public String handle(CreateRouteCommand command) {
        var id = new RouteId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException("A route with id '" + command.id() + "' already exists");
        }
        repository.save(Route.of(id, new Name(command.name()), command.priority(), command.role(),
                command.tenant(), command.locale(), command.routePrefix(), command.channel(), command.targetAgentId(),
                new Guardrails(command.inputGuardrailAgentIds(), command.outputGuardrailAgentIds(),
                        Guardrails.Failure.parse(command.guardrailFailure()))));
        return id.value();
    }
}
