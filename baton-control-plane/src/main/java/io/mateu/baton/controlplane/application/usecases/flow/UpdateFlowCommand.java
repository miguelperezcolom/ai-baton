package io.mateu.baton.controlplane.application.usecases.flow;

public record UpdateFlowCommand(String id, String name, String description, String definition,
                                boolean enabled) {
}
