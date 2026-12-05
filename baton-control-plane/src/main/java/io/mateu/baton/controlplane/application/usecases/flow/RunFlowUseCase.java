package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.flows.FlowRunLog;
import io.mateu.baton.controlplane.application.out.flows.FlowRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Starts a run of a published flow on behalf of a person, and keeps who it was.
 *
 * <p>The engine's processes API has no field for who started a process and Baton calls it as a
 * service, so the person is kept twice: in Baton's own record (shown in Recent runs, and not
 * editable from the engine) and as the process variable {@value #STARTED_BY}, for the flow's steps
 * and the engine's console. A run's variables may not set that name themselves.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RunFlowUseCase {

    public static final String STARTED_BY = "batonStartedBy";

    final FlowRunner runner;
    final FlowRunLog runLog;
    final Clock clock = Clock.systemDefaultZone();

    public FlowRunner.Run handle(String flowId, String businessKey, Map<String, Object> variables, String startedBy) {
        if (startedBy == null || startedBy.isBlank()) {
            throw new IllegalArgumentException("A run is started by someone: no signed-in user");
        }
        if (variables != null && variables.containsKey(STARTED_BY)) {
            throw new IllegalArgumentException("'" + STARTED_BY + "' is set by Baton: remove it from the run's variables");
        }
        var all = new LinkedHashMap<String, Object>(variables == null ? Map.of() : variables);
        all.put(STARTED_BY, startedBy);
        var run = runner.start(flowId, businessKey, all);
        if (run.id() != null) {
            runLog.record(new FlowRunLog.Entry(run.id(), flowId, businessKey, startedBy, LocalDateTime.now(clock)));
        }
        log.info("Flow {} started by {}: run {} ({})", flowId, startedBy, run.id(), run.status());
        return run;
    }

    /** The latest runs of a flow, each with who started it when Baton did. */
    public List<RecentRun> recent(String flowId, int limit) {
        var runs = runner.recent(flowId, limit);
        var starters = runLog.of(runs.stream().map(FlowRunner.Run::id).toList());
        return runs.stream().map(r -> new RecentRun(r,
                starters.containsKey(r.id()) ? starters.get(r.id()).startedBy() : null)).toList();
    }

    public record RecentRun(FlowRunner.Run run, String startedBy) {
    }
}
