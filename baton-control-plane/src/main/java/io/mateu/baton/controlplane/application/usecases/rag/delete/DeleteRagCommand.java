package io.mateu.baton.controlplane.application.usecases.rag.delete;

import java.util.List;

public record DeleteRagCommand(List<String> ids) {
}
