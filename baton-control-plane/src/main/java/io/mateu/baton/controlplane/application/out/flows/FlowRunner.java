package io.mateu.baton.controlplane.application.out.flows;

import java.util.List;
import java.util.Map;

/**
 * Starts a published flow in the engine and reads its recent runs. A port: the engine is
 * EventConductor, reached over its processes API.
 */
public interface FlowRunner {

    /** Whether an engine is configured. Without one, flows are published but not run from here. */
    boolean available();

    /**
     * Starts a run of {@code flowId}. With a business key, a run that already has it is answered
     * instead of starting another (the engine's idempotency).
     *
     * @throws IllegalArgumentException when the engine refuses it, in its words
     */
    Run start(String flowId, String businessKey, Map<String, Object> variables);

    /** The latest runs of {@code flowId}, newest first. */
    List<Run> recent(String flowId, int limit);

    /** Where a person opens the engine's console, or null. */
    String consoleUrl();

    record Run(String id, String businessKey, String status, String created, String finished,
               int completionPercentage) {
    }
}
