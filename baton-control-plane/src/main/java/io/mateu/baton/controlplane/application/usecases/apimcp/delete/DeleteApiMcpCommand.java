package io.mateu.baton.controlplane.application.usecases.apimcp.delete;

import java.util.List;

public record DeleteApiMcpCommand(List<String> ids) {
}
