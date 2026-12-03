package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagKind;

import java.time.LocalDateTime;

public record RagDto(
        String id,
        String name,
        RagKind kind,
        String connectionUrl,
        String collection,
        String embeddingLlmId,
        int topK,
        String description,
        boolean enabled,
        LocalDateTime created) {
}
