package io.mateu.baton.controlplane.application.usecases.agent.delete;

import java.util.List;

public record DeleteAgentCommand(List<String> ids) {
}
