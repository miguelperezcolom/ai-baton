package io.mateu.baton.controlplane.application.usecases.flow;

/** {@code definition} is YAML or JSON; blank starts the flow from a start and an end. */
public record CreateFlowCommand(String id, String name, String description, String definition) {
}
