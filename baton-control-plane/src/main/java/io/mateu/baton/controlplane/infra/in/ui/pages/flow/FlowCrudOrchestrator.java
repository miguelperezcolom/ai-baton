package io.mateu.baton.controlplane.infra.in.ui.pages.flow;

import io.mateu.baton.controlplane.application.out.query.FlowQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.FlowDto;
import io.mateu.baton.controlplane.application.out.query.dto.FlowRow;
import io.mateu.baton.controlplane.application.usecases.flow.DeleteFlowCommand;
import io.mateu.baton.controlplane.application.usecases.flow.DeleteFlowUseCase;
import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueCrud;
import io.mateu.uidl.annotations.Title;
import io.mateu.uidl.data.NoFilters;
import io.mateu.uidl.interfaces.HttpRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import java.util.List;

/** The flows catalogue: automations Baton keeps and EventConductor runs. */
@Service
@RequiredArgsConstructor
@Scope("prototype")
@Title("Flows")
public class FlowCrudOrchestrator extends CatalogueCrud<
        FlowViewModel, FlowViewModel, FlowViewModel, NoFilters, FlowRow, String, FlowDto> {

    final FlowViewModel viewModel;
    final DeleteFlowUseCase deleteFlowUseCase;
    final FlowQueryService queryService;

    @Override
    protected FlowViewModel editor() {
        return viewModel;
    }

    @Override
    protected FlowQueryService queries() {
        return queryService;
    }

    @Override
    public void deleteAllById(List<String> selectedIds, HttpRequest httpRequest) {
        deleteFlowUseCase.handle(new DeleteFlowCommand(selectedIds));
    }
}
