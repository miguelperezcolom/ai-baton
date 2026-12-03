package io.mateu.baton.controlplane.application.usecases.mcp.update;

import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;

public record UpdateMcpCommand(String id, String name, String url, McpTransport transport,
                               Long timeoutSeconds, String description, boolean enabled) {
}
