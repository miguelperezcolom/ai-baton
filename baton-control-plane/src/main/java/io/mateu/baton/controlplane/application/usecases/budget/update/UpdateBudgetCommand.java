package io.mateu.baton.controlplane.application.usecases.budget.update;

import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetPeriod;
import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetScope;

public record UpdateBudgetCommand(String id, String name, BudgetScope scope, String subjectId,
                                  BudgetPeriod period, long limitTokens, boolean enabled) {
}
