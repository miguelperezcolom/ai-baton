package io.mateu.baton.controlplane.application.out.query;

import io.mateu.baton.controlplane.application.out.query.dto.BudgetDto;
import io.mateu.baton.controlplane.application.out.query.dto.BudgetRow;

public interface BudgetQueryService extends QueryService<BudgetDto, BudgetRow, String> {
}
