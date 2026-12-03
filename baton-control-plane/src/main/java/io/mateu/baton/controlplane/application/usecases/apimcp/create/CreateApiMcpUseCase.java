package io.mateu.baton.controlplane.application.usecases.apimcp.create;

import io.mateu.baton.controlplane.application.out.repository.ApiMcpRepository;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.ApiMcp;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiMcpId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateApiMcpUseCase {

    final ApiMcpRepository repository;

    @Transactional
    public String handle(CreateApiMcpCommand command) {
        var id = new ApiMcpId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException(
                    "An API MCP server with id '" + command.id() + "' already exists");
        }
        repository.save(ApiMcp.of(id, new Name(command.name()), command.kind(),
                Endpoint.ofNullable(command.baseUrl()), Endpoint.ofNullable(command.specUrl()),
                command.specContent(), command.auth(), command.description()));
        return id.value();
    }
}
