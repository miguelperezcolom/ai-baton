package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import io.mateu.baton.controlplane.domain.aggregates.flow.Flow;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowPublication;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class FlowDBRepository implements FlowRepository {

    final FlowEntityRepository entities;

    @Override
    public Flow save(Flow flow) {
        var e = entities.findById(flow.getId().value()).orElseGet(FlowEntity::new);
        e.setId(flow.getId().value());
        e.setName(flow.getName().value());
        e.setDescription(flow.getDescription());
        e.setDefinition(flow.getDefinition());
        e.setEnabled(flow.getEnabled().value());
        e.setCreated(flow.getCreated().value());
        e.setUpdated(flow.getUpdated() == null ? null : flow.getUpdated().value());
        var publication = flow.getPublication();
        e.setPublishedRevision(publication.revision());
        e.setPublishedAt(publication.at());
        e.setPublishError(publication.error());
        entities.save(e);
        return flow;
    }

    @Override
    public Optional<Flow> findById(FlowId id) {
        return entities.findById(id.value()).map(FlowDBRepository::toDomain);
    }

    @Override
    public List<Flow> findAll() {
        return entities.findAll().stream().map(FlowDBRepository::toDomain).toList();
    }

    @Override
    public void deleteAllById(List<FlowId> ids) {
        entities.deleteAllById(ids.stream().map(FlowId::value).toList());
    }

    @Override
    public boolean existsById(FlowId id) {
        return entities.existsById(id.value());
    }

    static Flow toDomain(FlowEntity e) {
        return new Flow(
                new FlowId(e.getId()),
                new Name(e.getName()),
                e.getDescription(),
                e.getDefinition(),
                new Enabled(e.isEnabled()),
                new Time(e.getCreated()),
                new Time(e.getUpdated()),
                new FlowPublication(e.getPublishedRevision(), e.getPublishedAt(), e.getPublishError()));
    }
}
