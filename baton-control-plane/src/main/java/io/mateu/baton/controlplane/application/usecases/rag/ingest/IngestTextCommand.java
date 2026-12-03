package io.mateu.baton.controlplane.application.usecases.rag.ingest;

public record IngestTextCommand(String ragId, String text) {
}
