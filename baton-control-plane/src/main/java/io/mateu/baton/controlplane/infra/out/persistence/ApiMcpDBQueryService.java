package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.query.ApiMcpQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ApiMcpDto;
import io.mateu.baton.controlplane.application.out.query.dto.ApiMcpRow;
import io.mateu.baton.controlplane.application.out.query.dto.StatusBadge;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import io.mateu.baton.controlplane.infra.in.ui.commons.paging.DbPaging;
import io.mateu.uidl.data.ListingData;
import io.mateu.uidl.data.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ApiMcpDBQueryService implements ApiMcpQueryService {

    final ApiMcpEntityRepository entities;

    @Override
    public ListingData<ApiMcpRow> findAll(String searchText, Object filters, Pageable pageable) {
        var springPageable = DbPaging.pageable(pageable);
        var page = searchText == null || searchText.isBlank()
                ? entities.findAll(springPageable)
                : entities.findByNameContainingIgnoreCase(searchText, springPageable);
        return DbPaging.listing(searchText, page, ApiMcpDBQueryService::toRow);
    }

    @Override
    public String getLabel(String id) {
        return entities.findById(id).map(ApiMcpEntity::getName).orElse("Unknown");
    }

    @Override
    public Optional<ApiMcpDto> getById(String id) {
        return entities.findById(id).map(ApiMcpDBQueryService::toDto);
    }

    @Override
    public List<ApiMcpDto> all() {
        return entities.findAll().stream().map(ApiMcpDBQueryService::toDto).toList();
    }

    @Override
    public long count() {
        return entities.count();
    }

    @Override
    public long countEnabled() {
        return entities.countByEnabledTrue();
    }

    static ApiMcpDto toDto(ApiMcpEntity e) {
        var api = ApiMcpDBRepository.toDomain(e);
        return new ApiMcpDto(
                e.getId(), e.getName(), ApiKind.valueOf(e.getKind()), e.getBaseUrl(), e.getSpecUrl(),
                e.getSpecContent(), api.getAuth(),
                // The boolean, never the value. Nothing outside the one method that decrypts should
                // be able to carry it — the same rule the LLM catalogue follows.
                api.getCredential().isSet(),
                api.getTools().stream()
                        .map(t -> new ApiMcpDto.ExposedToolDto(t.operation(), t.toolName(),
                                t.description(), t.requiredRoles(), t.exposed() == null || t.exposed()))
                        .toList(),
                e.getDescription(), e.isEnabled(), e.getCreated());
    }

    static ApiMcpRow toRow(ApiMcpEntity e) {
        var api = ApiMcpDBRepository.toDomain(e);
        return new ApiMcpRow(e.getId(), e.getName(), e.getKind(), e.getBaseUrl(),
                api.exposedTools().size(),
                api.getCredential().isSet() ? "set" : "missing",
                // Catalogued but offering nothing is the state worth seeing in a listing: the entry
                // looks finished and an agent given it gets no tools at all.
                StatusBadge.of(!e.isEnabled() ? "disabled"
                        : api.exposedTools().isEmpty() ? "no tools yet"
                        : "enabled"));
    }
}
