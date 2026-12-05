package io.mateu.baton.controlplane.application.usecases.flow;

/**
 * Published when the flow catalogue changed. Publication listens for it after the change has been
 * committed, so the engine is never handed a flow the database then rolls back.
 */
public record FlowsChanged(String reason) {
}
