package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.budget.Budget;
import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetId;

public interface BudgetRepository extends Repository<Budget, BudgetId> {
}
