package io.mateu.baton.controlplane.infra.in.ui.pages.mcp;

import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueEditor;
import io.mateu.baton.controlplane.application.out.probe.ConnectionProbe;
import io.mateu.baton.controlplane.application.out.query.dto.McpDto;
import io.mateu.baton.controlplane.application.out.repository.McpRepository;
import io.mateu.baton.controlplane.application.usecases.mcp.create.CreateMcpCommand;
import io.mateu.baton.controlplane.application.usecases.mcp.create.CreateMcpUseCase;
import io.mateu.baton.controlplane.application.usecases.mcp.update.UpdateMcpCommand;
import io.mateu.baton.controlplane.application.usecases.mcp.update.UpdateMcpUseCase;
import io.mateu.baton.controlplane.domain.aggregates.mcp.Mcp;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;
import io.mateu.uidl.annotations.Action;
import io.mateu.uidl.annotations.Toolbar;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.Hidden;
import io.mateu.uidl.annotations.HiddenInCreate;
import io.mateu.uidl.annotations.HiddenInList;
import io.mateu.uidl.annotations.Multiline;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.data.State;
import io.mateu.uidl.data.Message;
import io.mateu.uidl.interfaces.HttpRequest;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@Scope("prototype")
@RequiredArgsConstructor
public class McpViewModel implements CatalogueEditor<McpDto> {

    @Section("Server")
    @ReadOnly
    @HiddenInCreate
    String id;

    @HiddenInList
    @Help("Only used when creating. Referenced by agents; cannot be changed afterwards.")
    String newId;

    @NotEmpty
    String name;

    @NotEmpty
    @Help("Absolute http(s) URL of the server itself, without /sse — e.g. http://crm:8108")
    String url;

    @NotEmpty
    McpTransport transport;

    @Help("Seconds a client waits before giving up on this server for one prompt. "
            + "It is not an error when it expires — the agent answers with fewer tools.")
    Long timeoutSeconds;

    @Multiline
    @Help("For whoever reads this catalogue. The tools themselves are not listed here: the "
            + "server declares them at connection time and they change without this being told.")
    String description;

    @Section("Caller's token")
    @Help("What this server receives of the token of the person the agent acts for. Forward: the "
            + "token as it came (the server can check who calls, and could reuse the token "
            + "anywhere else that accepts it). Exchange: a token the identity provider issues for "
            + "this server only (RFC 8693), still the same person. None: no token.")
    io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpCallerToken.Mode callerToken =
            io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpCallerToken.Mode.FORWARD;

    @HiddenInList
    @Hidden("state.callerToken != 'EXCHANGE'")
    @Help("Who the exchanged token is for: in Keycloak, this server's client id")
    String tokenAudience;

    @Section("Status")
    boolean enabled;

    @ReadOnly
    @HiddenInList
    @Help("Result of the last 'Test connection' in this session. Not stored.")
    String lastProbe;

    final CreateMcpUseCase createMcpUseCase;
    final UpdateMcpUseCase updateMcpUseCase;
    final McpRepository repository;
    final ConnectionProbe<Mcp> probe;

    public String create(HttpRequest httpRequest) {
        return createMcpUseCase.handle(new CreateMcpCommand(newId, name, url, transport,
                timeoutSeconds, description, callerToken == null ? null : callerToken.name(), tokenAudience));
    }

    public void save(HttpRequest httpRequest) {
        updateMcpUseCase.handle(new UpdateMcpCommand(id, name, url, transport, timeoutSeconds,
                description, enabled, callerToken == null ? null : callerToken.name(), tokenAudience));
    }

    /**
     * Probes what is stored, not what is on screen. An unsaved edit reporting "reachable" about
     * the previous URL is the one result that would actively mislead.
     */
    @Toolbar
    @Action(idempotent = true)
    public Object testConnection(HttpRequest httpRequest) {
        var stored = repository.findById(new McpId(id))
                .orElseThrow(() -> new IllegalStateException("Save this server before probing it"));
        var result = probe.probe(stored);
        lastProbe = (result.reachable() ? "OK — " : "Unreachable — ") + result.detail();
        return List.of(result.reachable() ? new Message(lastProbe) : Message.error(lastProbe),
                new State(this));
    }

    @Override
    public String id() {
        return id;
    }

    public McpViewModel load(McpDto dto) {
        id = dto.id();
        newId = dto.id();
        name = dto.name();
        url = dto.url();
        transport = dto.transport();
        timeoutSeconds = dto.timeoutSeconds();
        description = dto.description();
        enabled = dto.enabled();
        callerToken = io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpCallerToken.of(
                dto.callerToken(), dto.tokenAudience()).mode();
        tokenAudience = dto.tokenAudience();
        lastProbe = null;
        return this;
    }

    @Override
    public String toString() {
        return id != null ? name : "New MCP server";
    }
}
