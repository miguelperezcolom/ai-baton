package io.mateu.baton.controlplane.application.out.flows;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;

/** Baton's own record of who started which run of a flow, since the engine keeps none. */
public interface FlowRunLog {

    void record(Entry entry);

    /** Who started each of {@code processIds}, for those Baton started. */
    Map<String, Entry> of(Collection<String> processIds);

    record Entry(String processId, String flowId, String businessKey, String startedBy, LocalDateTime startedAt) {
    }
}
