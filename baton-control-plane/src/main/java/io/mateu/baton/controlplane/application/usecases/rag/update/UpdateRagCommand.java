package io.mateu.baton.controlplane.application.usecases.rag.update;

import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagKind;

public record UpdateRagCommand(String id, String name, RagKind kind, String connectionUrl,
                               String collection, String embeddingLlmId, Integer topK,
                               String description, boolean enabled) {
}
