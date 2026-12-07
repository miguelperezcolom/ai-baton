package io.mateu.baton.controlplane.infra.in.ui.pages.claudecode;

import io.mateu.baton.controlplane.application.out.query.ClaudeCodeAccountQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto;
import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountRow;
import io.mateu.baton.controlplane.application.usecases.claudecode.DeleteClaudeCodeAccountCommand;
import io.mateu.baton.controlplane.application.usecases.claudecode.DeleteClaudeCodeAccountUseCase;
import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueCrud;
import io.mateu.uidl.annotations.Title;
import io.mateu.uidl.data.NoFilters;
import io.mateu.uidl.interfaces.HttpRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import java.util.List;

/** The CRUD of the Claude Code accounts: listing, form and queries in {@link CatalogueCrud}. */
@Service
@RequiredArgsConstructor
@Scope("prototype")
@Title("Claude Code accounts")
public class ClaudeCodeAccountCrudOrchestrator extends CatalogueCrud<
        ClaudeCodeAccountViewModel, ClaudeCodeAccountViewModel, ClaudeCodeAccountViewModel, NoFilters,
        ClaudeCodeAccountRow, String, ClaudeCodeAccountDto> {

    final ClaudeCodeAccountViewModel viewModel;
    final DeleteClaudeCodeAccountUseCase deleteUseCase;
    final ClaudeCodeAccountQueryService queryService;

    @Override
    protected ClaudeCodeAccountViewModel editor() {
        return viewModel;
    }

    @Override
    protected ClaudeCodeAccountQueryService queries() {
        return queryService;
    }

    @Override
    public void deleteAllById(List<String> selectedIds, HttpRequest httpRequest) {
        deleteUseCase.handle(new DeleteClaudeCodeAccountCommand(selectedIds));
    }
}
