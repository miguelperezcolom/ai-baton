package io.mateu.baton.controlplane.application.out.flows;

import java.util.List;

/**
 * Where published flows go so the workflow engine picks them up.
 *
 * <p>Always the whole set, never a delta: {@code files} is every flow that should be live, and
 * anything published before and missing now is withdrawn. Idempotent, so publishing the same set
 * twice changes nothing and a failed publication is fixed by the next one.
 */
public interface FlowPublisher {

    /** One workflow definition file: the flow's id and the definition as YAML. */
    record FlowFile(String flowId, String yaml) {
    }

    /**
     * @param revision the revision the set is now published at
     * @param changed  whether this call changed anything
     * @param warning  a problem that did not stop publication (the engine could not be told), or null
     */
    record Result(String revision, boolean changed, String warning) {
    }

    Result publish(List<FlowFile> files);
}
