package io.mateu.baton.controlplane.application.usecases.budget.create;

import io.mateu.baton.controlplane.application.out.repository.BudgetRepository;
import io.mateu.baton.controlplane.domain.aggregates.budget.Budget;
import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateBudgetUseCase {

    final BudgetRepository repository;

    @Transactional
    public String handle(CreateBudgetCommand command) {
        var id = new BudgetId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException("A budget with id '" + command.id() + "' already exists");
        }
        repository.save(Budget.of(id, new Name(command.name()), command.scope(),
                command.subjectId(), command.period(), command.limitTokens()));
        return id.value();
    }
}
