package io.mateu.baton.controlplane.application.usecases.rag.search;

public record SearchRagCommand(String ragId, String query, Integer topK) {
}
