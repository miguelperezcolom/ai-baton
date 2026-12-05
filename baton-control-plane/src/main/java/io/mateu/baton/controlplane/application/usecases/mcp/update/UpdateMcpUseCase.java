package io.mateu.baton.controlplane.application.usecases.mcp.update;

import io.mateu.baton.controlplane.application.out.repository.McpRepository;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class UpdateMcpUseCase {

    final McpRepository repository;

    @Transactional
    public void handle(UpdateMcpCommand command) {
        var mcp = repository.findById(new McpId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException("No MCP server with id '" + command.id() + "'"));
        mcp.update(new Name(command.name()), new Endpoint(command.url()), command.transport(),
                Duration.ofSeconds(command.timeoutSeconds() == null ? 60 : command.timeoutSeconds()),
                command.description(), new Enabled(command.enabled()));
        mcp.callerToken(io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpCallerToken.of(
                command.callerToken(), command.tokenAudience()));
        repository.save(mcp);
    }
}
