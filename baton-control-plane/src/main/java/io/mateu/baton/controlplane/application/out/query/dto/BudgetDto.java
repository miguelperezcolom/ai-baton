package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetPeriod;
import io.mateu.baton.controlplane.domain.aggregates.budget.vo.BudgetScope;

import java.time.LocalDateTime;

public record BudgetDto(String id, String name, BudgetScope scope, String subjectId,
                        BudgetPeriod period, long limitTokens, boolean enabled,
                        LocalDateTime created) {
}
