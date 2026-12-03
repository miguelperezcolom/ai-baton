package io.mateu.baton.controlplane.application.usecases.llm.delete;

import java.util.List;

public record DeleteLlmCommand(List<String> ids) {
}
