package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.application.out.query.ClaudeCodeAccountQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto;
import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountRow;
import io.mateu.baton.controlplane.application.out.query.dto.StatusBadge;
import io.mateu.baton.controlplane.infra.in.ui.commons.paging.DbPaging;
import io.mateu.uidl.data.ListingData;
import io.mateu.uidl.data.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ClaudeCodeAccountDBQueryService implements ClaudeCodeAccountQueryService {

    final ClaudeCodeAccountEntityRepository entities;

    @Override
    public ListingData<ClaudeCodeAccountRow> findAll(String searchText, Object filters, Pageable pageable) {
        var springPageable = DbPaging.pageable(pageable);
        var page = searchText == null || searchText.isBlank()
                ? entities.findAll(springPageable)
                : entities.findByNameContainingIgnoreCase(searchText, springPageable);
        return DbPaging.listing(searchText, page, ClaudeCodeAccountDBQueryService::toRow);
    }

    @Override
    public String getLabel(String id) {
        return entities.findById(id).map(ClaudeCodeAccountEntity::getName).orElse("Unknown");
    }

    @Override
    public Optional<ClaudeCodeAccountDto> getById(String id) {
        return entities.findById(id).map(ClaudeCodeAccountDBQueryService::toDto);
    }

    @Override
    public List<ClaudeCodeAccountDto> all() {
        return entities.findAll().stream().map(ClaudeCodeAccountDBQueryService::toDto).toList();
    }

    @Override
    public long count() {
        return entities.count();
    }

    @Override
    public long countEnabled() {
        return entities.countByEnabledTrue();
    }

    static ClaudeCodeAccountDto toDto(ClaudeCodeAccountEntity e) {
        var account = ClaudeCodeAccountDBRepository.toDomain(e);
        return new ClaudeCodeAccountDto(e.getId(), e.getName(), e.getOwner(), e.getDescription(),
                account.getSettings(), account.getToken().isSet(), account.getGithubToken().isSet(),
                e.isEnabled(), e.getCreated());
    }

    static ClaudeCodeAccountRow toRow(ClaudeCodeAccountEntity e) {
        var account = ClaudeCodeAccountDBRepository.toDomain(e);
        var settings = account.getSettings();
        return new ClaudeCodeAccountRow(e.getId(), e.getName(), e.getOwner(),
                settings.model() == null ? "default" : settings.model(),
                settings.permissionMode().cli(),
                account.getToken().isSet() ? "set" : "missing",
                StatusBadge.of(!e.isEnabled() ? "disabled"
                        : !account.getToken().isSet() ? "no credential"
                        : "enabled"));
    }
}
