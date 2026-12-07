package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.flows.FlowRunLog;
import io.mateu.baton.controlplane.application.out.flows.FlowRunner;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunFlowUseCaseTest {

    private final AtomicReference<Map<String, Object>> sent = new AtomicReference<>();
    private final Map<String, FlowRunLog.Entry> logged = new HashMap<>();

    private final FlowRunner runner = new FlowRunner() {
        @Override
        public boolean available() {
            return true;
        }

        @Override
        public Run start(String flowId, String businessKey, Map<String, Object> variables) {
            sent.set(variables);
            return new Run("p-1", businessKey, "RUNNING", "2026-12-04T10:00:00", null, 0);
        }

        @Override
        public List<Run> recent(String flowId, int limit) {
            return List.of(new Run("p-1", null, "COMPLETED", null, null, 100),
                    new Run("p-cron", null, "COMPLETED", null, null, 100));
        }

        @Override
        public String consoleUrl() {
            return null;
        }
    };

    private final FlowRunLog runLog = new FlowRunLog() {
        @Override
        public void record(Entry entry) {
            logged.put(entry.processId(), entry);
        }

        @Override
        public Map<String, Entry> of(Collection<String> processIds) {
            var found = new HashMap<String, Entry>();
            processIds.forEach(id -> {
                if (logged.containsKey(id)) {
                    found.put(id, logged.get(id));
                }
            });
            return found;
        }
    };

    private final RunFlowUseCase useCase = new RunFlowUseCase(runner, runLog);

    @Test
    void passes_who_started_it_to_the_process_and_keeps_it() {
        useCase.handle("hello-flow", "K-1", Map.of("id", "B-1"), "ada");

        assertThat(sent.get()).containsEntry("id", "B-1").containsEntry(RunFlowUseCase.STARTED_BY, "ada");
        assertThat(logged.get("p-1").startedBy()).isEqualTo("ada");
        assertThat(logged.get("p-1").flowId()).isEqualTo("hello-flow");
    }

    @Test
    void the_runs_variables_cannot_say_who_started_it() {
        assertThatThrownBy(() -> useCase.handle("hello-flow", null, Map.of(RunFlowUseCase.STARTED_BY, "mallory"), "ada"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(sent.get()).isNull();
    }

    @Test
    void refuses_a_run_without_a_signed_in_person() {
        assertThatThrownBy(() -> useCase.handle("hello-flow", null, Map.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recent_runs_say_who_started_those_baton_started() {
        useCase.handle("hello-flow", null, Map.of(), "ada");

        var recent = useCase.recent("hello-flow", 10);

        assertThat(recent).extracting(RunFlowUseCase.RecentRun::startedBy).containsExactly("ada", null);
    }
}
