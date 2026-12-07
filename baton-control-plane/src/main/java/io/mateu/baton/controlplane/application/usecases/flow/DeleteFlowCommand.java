package io.mateu.baton.controlplane.application.usecases.flow;

import java.util.List;

public record DeleteFlowCommand(List<String> ids) {
}
