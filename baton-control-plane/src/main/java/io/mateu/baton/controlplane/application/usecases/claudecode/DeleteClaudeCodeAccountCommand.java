package io.mateu.baton.controlplane.application.usecases.claudecode;

import java.util.List;

public record DeleteClaudeCodeAccountCommand(List<String> ids) {
}
