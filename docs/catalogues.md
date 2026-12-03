# Baton catalogues

Everything an agent is made of lives in the control plane's catalogues, in its PostgreSQL
database. Each catalogue is a page in the console, and each can also be declared as YAML (see
`gitops.md`; the YAML field names are given below where they differ from the console).

## Fields every Baton catalogue entry has

- **Id**: chosen when the entry is created ("New id" in the console) and fixed afterwards. Other
  entries refer to it, so renaming would break them.
- **Name**: required, for people.
- **Enabled**: a disabled entry stays in the catalogue and keeps its id, but it is left out of what
  the agents are served. Disable rather than delete when you might want it back.

References between catalogues are by id and are checked when an agent is resolved, not only when
it is saved: a disabled or deleted MCP server, RAG source or peer is dropped with a warning; a
missing or unusable model refuses the agent.

## Models (LLMs) catalogue

A model an agent can chat with, or that a RAG source embeds with.

| Field | Meaning |
|---|---|
| `provider` | `ANTHROPIC`, `OPENAI`, `OPENAI_COMPATIBLE`, `BEDROCK` or `VERTEX`. Only the first three can be used; `BEDROCK` and `VERTEX` can be catalogued but are reported as "provider not supported". |
| `model` | The provider's model id, verbatim (for example `claude-sonnet-5-5`, `qwen2.5:3b`). Not validated. |
| `baseUrl` | Required for `OPENAI_COMPATIBLE` (Ollama, vLLM, a gateway); empty for a provider's own endpoint. With or without a trailing `/v1`. |
| `temperature` | Between 0 and 1. |
| `maxTokens` | At least 256. |
| credential | The API key. Write-only (see below). In YAML, `credentialEnv` names an environment variable instead. |

The listing shows why a model can or cannot be served: `usable`, `disabled`,
`provider not supported` or `no credential`.

The credential cannot be read back. "Credential" shows `set` or `missing`. To change it, type the
key in "New api key" and use the "Replace credential" action; saving the form never touches the
stored key. To stop using a model, disable it.

A model cannot be deleted while an agent uses it or a RAG source embeds with it.

## How Baton stores credentials

Model API keys, API secrets and RAG connection URLs are encrypted with AES-256-GCM under
`BATON_CRYPTO_KEY` (32 bytes, base64; generate one with `openssl rand -base64 32`). The key exists
only in the control plane's environment.

- Without `BATON_CRYPTO_KEY` the console works, but credentials cannot be stored or read and the
  first-start seed does not run.
- There is no re-wrapping. Changing `BATON_CRYPTO_KEY` makes every stored credential unreadable:
  rotating it means entering the keys again.
- The encryption protects database dumps, backups and table reads. Anyone with both the database
  and the key can decrypt.

The only places that decrypt are the `/internal/**` endpoints that hand a running service what it
needs, which are protected by the service token (see `security.md`).

## MCP servers catalogue

An MCP server somebody else runs. Baton does not store its tool list: the agent asks the server
for its tools each time it connects.

| Field | Meaning |
|---|---|
| `url` | Absolute http(s) URL of the server. With no path (`http://crm:8108`) the transport's usual endpoint is used: `/sse` for `SSE`, `/mcp` for `STREAMABLE_HTTP`. With a path (`http://api-mcp:8113/orders/mcp`) that path is the endpoint. |
| `transport` | `SSE` or `STREAMABLE_HTTP`. |
| `timeoutSeconds` | Default 60. |
| `description` | For people reading the catalogue. |

"Test connection" probes that endpoint with a `GET`.

How each runtime connects:

- The chat agent runtime opens a new connection to every MCP server for every prompt, with the
  entry's transport and endpoint, a 5-second connect timeout and `timeoutSeconds` as the request
  timeout. It forwards the caller's
  `Authorization` header, so the server can apply its own authorization. A server that does not
  connect is skipped and the agent answers with fewer tools.
- The workflow worker uses the entry's transport, endpoint and `timeoutSeconds` too. It authenticates
  with its own client-credentials token.

If a server exposes an MCP prompt named `system-context`, its text is added to the agent's system
prompt.

## APIs as MCP catalogue

An existing REST API, of which you choose operations to offer as tools. `baton-api-mcp` reads this
catalogue every 30 seconds and serves each usable entry as an MCP server at
`http://<api-mcp>:8113/{id}/mcp` (Streamable HTTP) and `/{id}/sse` (SSE).

| Field | Meaning |
|---|---|
| `kind` (YAML: `apiKind`) | `REST` (an OpenAPI document) or `SOAP`. `SOAP` can be catalogued, but importing and serving it is refused. |
| `baseUrl` | Where calls go. The spec's own server list is ignored. |
| `specUrl` | Where the OpenAPI document is fetched from. |
| `description` | Sent to MCP clients as the server's instructions. |
| secret | The API's credential, encrypted and write-only, replaced with "Replace credential". In YAML, `credentialEnv`. |
| tools | The offer: one row per exposed operation. |

Each tool has `operation` (`GET /orders/{id}`: method and path as the spec declares them),
`toolName` (unique within the API), `description` (required: it is what the model reads to decide
whether to call the tool) and `requiredRoles` (empty means anyone).

"Import operations" reads the spec and adds the operations not yet in the table, with the spec's
summary as a starting description. Delete the rows you do not want to offer, then save.

An entry is served only when it is enabled and has at least one tool. A tool whose operation is no
longer in the spec is dropped. A tool with `requiredRoles` is served only when `baton-api-mcp` can
verify tokens (`BATON_OIDC_JWKS_URI` set); the caller's token must then carry one of the roles.

The secret goes where the spec's first security scheme says: an API-key header, query parameter
or cookie; otherwise the `Authorization` header (`Bearer <secret>`, or the secret as stored when it
already contains a space, such as `Basic abc`). Request bodies are passed as a `body` argument.
Responses longer than 60,000 characters are truncated; calls time out after 45 seconds.

To give an agent these tools, catalogue the endpoint as an MCP server and tick it on the agent.
Note the chat runtime's SSE path behaviour described under "MCP servers catalogue".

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

## Agents catalogue

An agent is a system prompt, one model, and what it may reach.

| Field (YAML) | Meaning |
|---|---|
| `llmId` (`llm`) | Required. The model it answers with. |
| `systemPrompt` | Required. |
| `description` | What it does. Other agents read it to decide when to delegate to it, and it is the A2A Agent Card description. |
| `mcpIds` (`mcp`) | MCP servers it may call. |
| `ragIds` (`rag`) | RAG sources it may search. |
| `peerAgentIds` (`peers`) | Other agents it may call over A2A, each offered as an `ask_<id>` tool. Never itself. |
| `outputSchema` | Optional JSON Schema. Used only by EventConductor workflows, and only when declared through GitOps (see `eventconductor.md`). |

"Preview resolved configuration" resolves the agent exactly as the runtime would and lists what
was served and any warnings, without the key.

## Budgets catalogue

A token cap: `scope` (`AGENT`, `LLM`, `USER` or `TENANT`), `subjectId` (YAML: `subject`), `period`
(`DAY` or `MONTH`, UTC) and `limitTokens`. See `routing-guardrails-budgets.md`.

## Routes catalogue

A rule that picks the agent for a prompt: `priority`, the optional conditions `role`, `tenant`,
`locale`, `routePrefix` and `channel`, the `targetAgentId` (YAML: `targetAgent`), input and output
guardrail agents, and `guardrailFailure` (`CLOSED` or `OPEN`). See `routing-guardrails-budgets.md`.

## Workflow agent executions page

Lists the workflow worker's executions (EventConductor `AGENT` steps) with their state and tokens.
It lets an operator load one, confirm the result of an uncertain tool call ("Confirm
reconciliation") or cancel an execution chain. The control plane forwards the operator's own token
to the worker at `BATON_WORKFLOW_WORKER_URL`. See `eventconductor.md`.
