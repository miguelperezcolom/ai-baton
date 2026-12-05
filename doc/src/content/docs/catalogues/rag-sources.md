---
title: "RAG sources"
description: "Vector store collections an agent can search, and how to fill them."
---

## RAG sources catalogue

A vector store collection an agent can search.

| Field | Meaning |
|---|---|
| `kind` (YAML: `store`) | `PGVECTOR`, `QDRANT` or `ELASTICSEARCH`. Only `PGVECTOR` can be searched; the others can be catalogued and are refused with a message. |
| `connectionUrl` | For pgvector, a JDBC URL such as `jdbc:postgresql://postgres:5432/baton?user=baton&password=...`. Stored encrypted. In YAML, `connectionUrl` or `connectionEnv`. |
| `collection` | The table. Created on first use, with its index and the `vector` extension, so the database user needs the right to create an extension. |
| `embeddingLlmId` | The id of the model that embeds queries and ingested text. It must be the model the collection was embedded with. Baton calls its OpenAI-shaped endpoint, `{baseUrl}/v1/embeddings` (`https://api.openai.com` when the model has no base URL), and the model needs a credential even when the server ignores it. Workflow agents accept only `OPENAI` and `OPENAI_COMPATIBLE` embedding models. |
| `topK` | How many chunks a search returns. Default 5; at most 20 per search. |
| `description` | Becomes the tool description the model reads. Say what is in the source and when to search it. |

Each RAG source becomes a `search_<id>` tool for the agent. The agent does not embed anything: the
tool posts the query to the control plane (`/internal/rag/{id}/search`), which embeds it and
queries the store.

From the console: "Test connection" opens a socket to the store's host and port, "Ingest text"
splits, embeds and stores pasted text, and "Try a query" searches like an agent would. Ingesting is
not idempotent (the same text twice is stored twice) and nothing in Baton removes ingested text.
