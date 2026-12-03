package io.mateu.baton.controlplane.application.usecases.apimcp.update;

import io.mateu.baton.controlplane.application.out.repository.ApiMcpRepository;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiMcpId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateApiMcpUseCase {

    final ApiMcpRepository repository;

    @Transactional
    public void handle(UpdateApiMcpCommand command) {
        var api = repository.findById(new ApiMcpId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No API MCP server with id '" + command.id() + "'"));
        api.update(new Name(command.name()), command.kind(), Endpoint.ofNullable(command.baseUrl()),
                Endpoint.ofNullable(command.specUrl()), command.specContent(), command.auth(),
                command.description(),
                new Enabled(command.enabled()));
        repository.save(api);
    }
}
