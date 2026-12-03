package io.mateu.baton.controlplane.application.usecases.budget.create;

import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetPeriod;
import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetScope;

public record CreateBudgetCommand(String id, String name, BudgetScope scope, String subjectId,
                                  BudgetPeriod period, long limitTokens) {
}
