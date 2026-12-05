package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.query.McpQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.McpDto;
import io.mateu.baton.controlplane.application.out.query.dto.McpRow;
import io.mateu.baton.controlplane.application.out.query.dto.StatusBadge;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;
import io.mateu.baton.controlplane.infra.in.ui.commons.paging.DbPaging;
import io.mateu.uidl.data.ListingData;
import io.mateu.uidl.data.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class McpDBQueryService implements McpQueryService {

    final McpEntityRepository entities;

    @Override
    public ListingData<McpRow> findAll(String searchText, Object filters, Pageable pageable) {
        var springPageable = DbPaging.pageable(pageable);
        var page = searchText == null || searchText.isBlank()
                ? entities.findAll(springPageable)
                : entities.findByNameContainingIgnoreCase(searchText, springPageable);
        return DbPaging.listing(searchText, page, McpDBQueryService::toRow);
    }

    @Override
    public String getLabel(String id) {
        return entities.findById(id).map(McpEntity::getName).orElse("Unknown");
    }

    @Override
    public Optional<McpDto> getById(String id) {
        return entities.findById(id).map(McpDBQueryService::toDto);
    }

    @Override
    public List<McpDto> all() {
        return entities.findAll().stream().map(McpDBQueryService::toDto).toList();
    }

    @Override
    public long count() {
        return entities.count();
    }

    @Override
    public long countEnabled() {
        return entities.countByEnabledTrue();
    }

    static McpDto toDto(McpEntity e) {
        return new McpDto(e.getId(), e.getName(), e.getUrl(),
                McpTransport.valueOf(e.getTransport()), e.getTimeoutSeconds(),
                e.getDescription(), e.isEnabled(), e.getCreated(), e.getCallerToken(), e.getTokenAudience());
    }

    static McpRow toRow(McpEntity e) {
        return new McpRow(e.getId(), e.getName(), e.getUrl(), e.getTransport(),
                StatusBadge.enabled(e.isEnabled()));
    }
}
