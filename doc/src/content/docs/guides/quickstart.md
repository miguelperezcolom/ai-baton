---
title: "Quickstart"
description: "Run the whole of Baton on one machine with Docker Compose and local models."
---

This guide runs the whole of Baton on one machine with Docker Compose: the control plane, the
agent runtime, the API MCP server, PostgreSQL, Keycloak, a Caddy proxy and Ollama for local models.
No API key is needed.

## Start Baton

From a checkout of the repository:

```bash
cd deploy/compose
cp .env.example .env
docker compose up --build
```

`--build` builds the three Baton images from the source. The first start also downloads the
Ollama models, which takes a while.

When the services are up, open http://localhost:8480 and sign in as `dev` with password `dev`.
That user has the `baton-admin` role the console requires.

Keycloak's admin console is at http://localhost:8180 (user `admin`, password `admin`). The realm is
`baton`, imported from `deploy/compose/keycloak/realm-baton.json`.

## What runs in the Baton compose stack

| Service | Address | Role |
|---|---|---|
| `proxy` (Caddy) | http://localhost:8480 | The one address for the browser. `/ai/*` goes to the agent runtime (unbuffered, for streaming), `/a2a/*` and `/internal/*` answer 404, everything else goes to the control plane. |
| `control-plane` | inside the network, port 8110 | Console, catalogues, `/internal/**` API. |
| `agent` | inside the network, port 8095 | Chat and A2A. |
| `api-mcp` | http://localhost:8113 | APIs as MCP servers, at `/{api-id}/mcp`. |
| `postgres` | inside the network | `pgvector/pgvector:pg17`. Database `baton`, with the `vector` extension; also creates `baton_workflow` and `eventconductor`. |
| `keycloak` | http://localhost:8180 | OIDC provider, in development mode. |
| `ollama` | http://localhost:11434 | Local models. |
| `ollama-pull` | (runs once) | Pulls the chat and embedding models into the `ollama` volume. |

The browser and the services reach Keycloak by different names (`localhost:8180` and
`keycloak:8180`), so compose sets `BATON_OIDC_ISSUER` to the browser's name and
`BATON_OIDC_JWKS_URI` to the internal one.

## Local models in the Baton quickstart

Ollama runs two models, pulled by `ollama-pull` on the first start:

- `qwen2.5:3b` for chat (`BATON_OLLAMA_CHAT_MODEL`)
- `nomic-embed-text` for embeddings (`BATON_OLLAMA_EMBEDDING_MODEL`)

The seeded model entry is an `OPENAI_COMPATIBLE` model at `http://ollama:11434` with the API key
`ollama` (Ollama ignores it, but Baton requires a key). Changing `BATON_OLLAMA_CHAT_MODEL` only
changes what is pulled: set `BATON_SEED_LLM_MODEL` to the same name, or edit the model in the
console.

## What the first start seeds

On its first start, when the LLM, MCP, RAG and agent catalogues are all empty, the control plane
seeds a working assistant (`CatalogueSeeder`). It needs `BATON_CRYPTO_KEY`; without it nothing is
seeded and the log says why.

| Entry | Id | Contents |
|---|---|---|
| Model | `default-llm` | "Default model": `BATON_SEED_LLM_PROVIDER`, `BATON_SEED_LLM_MODEL`, `BATON_SEED_LLM_BASE_URL`, key `BATON_SEED_LLM_API_KEY`, temperature 0.2, max tokens 4096. |
| MCP servers | from `BATON_SEED_MCP_SERVERS` | One entry per `id=url` pair. |
| Model | `embeddings` | "Embeddings": `OPENAI_COMPATIBLE`, model `BATON_SEED_EMBEDDINGS_MODEL`, base URL `BATON_SEED_EMBEDDINGS_URL`. |
| RAG source | `baton-docs` | "Baton documentation": `PGVECTOR` at `BATON_SEED_RAG_URL`, table `baton_docs_vectors`, embedded with `embeddings`, top K 5. |
| Agent | `assistant` (`BATON_DEFAULT_AGENT_ID`) | "Assistant": the default prompt, `default-llm`, the seeded MCP servers and `baton-docs`. |

The embedding model and the RAG source are seeded only when both `BATON_SEED_RAG_URL` and
`BATON_SEED_EMBEDDINGS_URL` are set; compose sets both. Baton's own documentation (the Markdown
files bundled in the control plane) is then embedded into `baton-docs` in the background. In
compose the control plane waits for `ollama-pull`, so the model is there; elsewhere the ingest
retries every 10 seconds, 18 times, in case the embedding model is still downloading; if it
gives up, the source stays empty and you can paste text into it from the console
(RAG sources, "Ingest text").

The seed runs once. A restart with entries in the catalogues seeds nothing, and seeded entries
are ordinary entries you can edit or delete. Set `BATON_SEED_ENABLED=false` to skip it.

## Using Claude instead of the local model

Set these in `.env` before the first start:

```bash
BATON_SEED_LLM_PROVIDER=ANTHROPIC
BATON_SEED_LLM_MODEL=claude-sonnet-5-5
BATON_SEED_LLM_BASE_URL=
BATON_SEED_LLM_API_KEY=sk-ant-...
```

`BATON_SEED_LLM_BASE_URL` must be present and empty: compose otherwise defaults it to the Ollama
address. If you leave `BATON_SEED_LLM_API_KEY` empty or unset, compose stores `ollama` as the key,
which Anthropic rejects. Either way you can set the real key later in the console: Models, edit
`default-llm`, type it in "New api key", then "Replace credential".

After the first start the seed no longer runs. To switch an existing installation, edit the
`default-llm` model in the console: change the provider and model, clear the base URL, save, and
replace its credential. The local `embeddings` model can stay as it is.

## Giving the Baton assistant MCP servers

`BATON_SEED_MCP_SERVERS` lists MCP servers for the seeded assistant, as `id=url` pairs separated
by commas:

```bash
BATON_SEED_MCP_SERVERS=crm=http://crm:8108,docs=http://docs-mcp:9000/sse
```

A URL that ends in `/sse` is catalogued with the `SSE` transport, any other with
`STREAMABLE_HTTP`. Malformed pairs are skipped with a warning. Like the rest of the seed, this only
applies to the first start; later, add servers in the console (MCP servers) and tick them on the
agent.

## Starting the Baton stack again

`docker compose down` keeps the `postgres` and `ollama` volumes, so the next `up` keeps your
catalogues and does not download the models again. `docker compose down -v` deletes them and the
next start seeds again.

The values in `.env.example` are for development only. See [Security](/guides/security/) before exposing anything.

To add EventConductor and the workflow worker, see [EventConductor](/guides/eventconductor/).
