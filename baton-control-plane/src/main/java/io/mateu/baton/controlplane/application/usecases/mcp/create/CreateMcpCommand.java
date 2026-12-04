package io.mateu.baton.controlplane.application.usecases.mcp.create;

import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;

public record CreateMcpCommand(String id, String name, String url, McpTransport transport,
                               Long timeoutSeconds, String description, String callerToken,
                               String tokenAudience) {

    public CreateMcpCommand(String id, String name, String url, McpTransport transport,
                            Long timeoutSeconds, String description) {
        this(id, name, url, transport, timeoutSeconds, description, null, null);
    }
}
