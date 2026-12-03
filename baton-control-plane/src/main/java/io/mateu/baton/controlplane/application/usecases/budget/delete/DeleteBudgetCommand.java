package io.mateu.baton.controlplane.application.usecases.budget.delete;

import java.util.List;

public record DeleteBudgetCommand(List<String> ids) {
}
