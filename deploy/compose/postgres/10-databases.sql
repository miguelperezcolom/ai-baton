-- The control plane's schema is Flyway's. pgvector holds the RAG sources (Baton's documentation
-- among them) in the same database; the durable workflow worker has a database of its own.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE DATABASE baton_workflow OWNER baton;
-- EventConductor's own, for compose.eventconductor.yaml.
CREATE DATABASE eventconductor OWNER baton;
