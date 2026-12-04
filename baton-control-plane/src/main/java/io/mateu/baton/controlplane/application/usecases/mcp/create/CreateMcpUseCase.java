package io.mateu.baton.controlplane.application.usecases.mcp.create;

import io.mateu.baton.controlplane.application.out.repository.McpRepository;
import io.mateu.baton.controlplane.domain.aggregates.mcp.Mcp;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class CreateMcpUseCase {

    final McpRepository repository;

    @Transactional
    public String handle(CreateMcpCommand command) {
        var id = new McpId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException("An MCP server with id '" + command.id() + "' already exists");
        }
        var mcp = Mcp.of(id, new Name(command.name()), new Endpoint(command.url()),
                command.transport(),
                command.timeoutSeconds() == null ? null : Duration.ofSeconds(command.timeoutSeconds()),
                command.description());
        mcp.callerToken(io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpCallerToken.of(
                command.callerToken(), command.tokenAudience()));
        repository.save(mcp);
        return id.value();
    }
}
