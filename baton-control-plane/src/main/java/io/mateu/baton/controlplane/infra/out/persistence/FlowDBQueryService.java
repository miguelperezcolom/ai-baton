package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.query.FlowQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.FlowDto;
import io.mateu.baton.controlplane.application.out.query.dto.FlowRow;
import io.mateu.baton.controlplane.application.out.query.dto.StatusBadge;
import io.mateu.baton.controlplane.application.usecases.flow.FlowDefinitions;
import io.mateu.baton.controlplane.infra.in.ui.commons.paging.DbPaging;
import io.mateu.uidl.data.ListingData;
import io.mateu.uidl.data.Pageable;
import io.mateu.uidl.data.Status;
import io.mateu.uidl.data.StatusType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class FlowDBQueryService implements FlowQueryService {

    final FlowEntityRepository entities;

    @Override
    public ListingData<FlowRow> findAll(String searchText, Object filters, Pageable pageable) {
        var springPageable = DbPaging.pageable(pageable);
        var page = searchText == null || searchText.isBlank()
                ? entities.findAll(springPageable)
                : entities.findByNameContainingIgnoreCase(searchText, springPageable);
        return DbPaging.listing(searchText, page, FlowDBQueryService::toRow);
    }

    @Override
    public String getLabel(String id) {
        return entities.findById(id).map(FlowEntity::getName).orElse("Unknown");
    }

    @Override
    public Optional<FlowDto> getById(String id) {
        return entities.findById(id).map(FlowDBQueryService::toDto);
    }

    @Override
    public List<FlowDto> all() {
        return entities.findAll().stream().map(FlowDBQueryService::toDto).toList();
    }

    @Override
    public long count() {
        return entities.count();
    }

    @Override
    public long countEnabled() {
        return entities.countByEnabledTrue();
    }

    static FlowDto toDto(FlowEntity e) {
        return new FlowDto(e.getId(), e.getName(), e.getDescription(), e.getDefinition(), e.isEnabled(),
                e.getCreated(), e.getUpdated(), e.getPublishedRevision(), e.getPublishedAt(), e.getPublishError());
    }

    static FlowRow toRow(FlowEntity e) {
        var definition = FlowDefinitions.read(e.getDefinition());
        var steps = definition.get("steps") instanceof List<?> list ? list.size() : 0;
        var revision = e.getPublishedRevision() == null ? "" : e.getPublishedRevision().substring(0,
                Math.min(8, e.getPublishedRevision().length()));
        return new FlowRow(e.getId(), e.getName(), triggerOf(definition), steps, status(e), revision);
    }

    /** How the flow starts, in a word: what someone scanning the list wants to know first. */
    static String triggerOf(Map<String, Object> definition) {
        var parts = new java.util.ArrayList<String>();
        if (definition.get("triggers") instanceof List<?> t && !t.isEmpty()) {
            parts.add(t.size() == 1 ? "event" : t.size() + " events");
        }
        if (definition.get("schedules") instanceof List<?> s && !s.isEmpty()) {
            parts.add(s.size() == 1 ? "schedule" : s.size() + " schedules");
        }
        if (definition.get("cronExpression") instanceof String c && !c.isBlank()) {
            parts.add("cron");
        }
        return parts.isEmpty() ? "manual / API" : String.join(", ", parts);
    }

    static Status status(FlowEntity e) {
        if (!e.isEnabled()) {
            return StatusBadge.enabled(false);
        }
        if (e.getPublishError() != null && !e.getPublishError().isBlank()) {
            return new Status(StatusType.DANGER, "Publication failed");
        }
        if (e.getPublishedRevision() == null) {
            return new Status(StatusType.WARNING, "Not published");
        }
        return new Status(StatusType.SUCCESS, "Published");
    }
}
