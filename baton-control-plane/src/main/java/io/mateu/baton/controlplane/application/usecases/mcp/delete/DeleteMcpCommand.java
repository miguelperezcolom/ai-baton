package io.mateu.baton.controlplane.application.usecases.mcp.delete;

import java.util.List;

public record DeleteMcpCommand(List<String> ids) {
}
