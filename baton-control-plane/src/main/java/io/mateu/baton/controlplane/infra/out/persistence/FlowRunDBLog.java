package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.flows.FlowRunLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FlowRunDBLog implements FlowRunLog {

    final FlowRunEntityRepository repository;

    @Override
    @Transactional
    public void record(Entry entry) {
        // A repeated business key answers the run that already exists: its first starter stays.
        if (!repository.existsById(entry.processId())) {
            repository.save(new FlowRunEntity(entry.processId(), entry.flowId(), entry.businessKey(),
                    entry.startedBy(), entry.startedAt()));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Entry> of(Collection<String> processIds) {
        return repository.findAllById(processIds).stream()
                .collect(Collectors.toMap(FlowRunEntity::getProcessId, e -> new Entry(e.getProcessId(),
                        e.getFlowId(), e.getBusinessKey(), e.getStartedBy(), e.getStartedAt())));
    }
}
