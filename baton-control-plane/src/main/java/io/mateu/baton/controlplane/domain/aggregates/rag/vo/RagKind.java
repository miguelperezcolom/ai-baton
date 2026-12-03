package io.mateu.baton.controlplane.domain.aggregates.rag.vo;

/**
 * Which vector store backs a retrieval source.
 *
 * <p>PGVECTOR is the one the agents retrieve from. QDRANT and ELASTICSEARCH can be catalogued but
 * are not searched yet.
 */
public enum RagKind {
    PGVECTOR,
    QDRANT,
    ELASTICSEARCH
}
