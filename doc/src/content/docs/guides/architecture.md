---
title: "Architecture"
description: "The services, the catalogues, and how a chat request is resolved and answered."
---

Baton is an open-source platform to run and govern AI agents. Agents are not code: they are
entries in catalogues (a system prompt, one model, MCP servers, RAG sources and other agents),
edited in a web console or declared as YAML in a Git repository. Routes, guardrails and budgets
decide which agent answers whom, what it may see and how much it may spend.

Baton is written in Java 21 with Spring Boot 4 and Spring AI 2. The console is built with Mateu.

```mermaid
flowchart LR
  U[Browser / app] -->|OIDC token| P[Proxy]
  P --> CP[Control plane<br/>console, catalogues]
  P -->|/ai| AG[Agent runtime<br/>chat, A2A]
  AG -->|/internal: resolve, search, usage| CP
  AG -->|MCP| MCP[Your MCP servers]
  AG -->|MCP| AM[API MCP server]
  AM -->|/internal: APIs| CP
  AM -->|REST / SOAP| API[Your APIs]
  AG -->|chat| LLM[Models]
  AG -->|turns, tasks| CC[Claude Code runner]
  CC -->|/internal: accounts| CP
  CC -->|claude CLI| SUB[A person's Claude subscription]
  CP --> DB[(PostgreSQL + pgvector)]
  EC[EventConductor] -->|AGENT step| WW[Workflow worker]
  WW -->|/internal| CP
```

## The Baton services

Baton is four services built from one repository (`baton-control-plane`, `baton-agent`,
`baton-api-mcp` and the optional `baton-claude-code`). None of them sits behind a gateway that
checks tokens for it: each one verifies the tokens it receives.

| Service | Default port | What it does |
|---|---|---|
| Control plane (`baton-control-plane`) | 8110 | The Mateu console, the catalogues and their PostgreSQL database, and the `/internal/**` API the other services read their configuration from. |
| Agent runtime (`baton-agent`) | 8095 | Runs the agents. Chat at `POST /ai/api/agent/stream` (SSE) and `POST /ai/api/agent/chat` (plain text); every agent over A2A at `/a2a/{agentId}`. |
| Workflow worker (`baton-agent` with `SPRING_PROFILES_ACTIVE=workflow`) | 8096 | The same image, run as the durable worker for EventConductor's `AGENT` step. It reads tasks from Kafka and has its own PostgreSQL database. |
| API MCP server (`baton-api-mcp`) | 8113 | Serves each entry of the "APIs as MCP" catalogue as an MCP server: Streamable HTTP at `/{id}/mcp` and SSE at `/{id}/sse`. |
| Claude Code runner (`baton-claude-code`) | 8120 | Optional. Runs Claude Code, with a person's own Claude subscription, for the agents that use a [Claude Code account](/catalogues/claude-code-accounts/): chat turns and background tasks, in a persistent workspace per account. Internal: only the agent runtime calls it. |

The agent runtime holds no agents of its own. For every prompt it asks the control plane which
agent answers and with what configuration, so a change in the console applies to the next prompt
without a restart.

## The Baton catalogues

The console has one page per catalogue. Every entry has an id (fixed once created), a name and an
enabled flag: a disabled entry stays in the catalogue but is left out of what the agents are served.

- **Models** (LLMs): a provider, a model id, sampling options and an encrypted API key. Also used
  as embedding models for RAG sources.
- **MCP servers**: MCP servers that someone else runs, whose tools an agent may use.
- **APIs as MCP**: an existing REST API (OpenAPI) or SOAP service (WSDL), of which you pick
  operations to offer as tools, and how Baton authenticates to it. `baton-api-mcp` serves them.
- **RAG sources**: a vector store collection and the embedding model it was embedded with.
- **Claude Code accounts**: a person's own Claude subscription (the token from
  `claude setup-token`), the repositories to clone and how Claude Code may work. Only its owner
  may use it.
- **Agents**: a system prompt, one model, MCP servers, RAG sources and peer agents it may call
  over A2A; or, instead of all that, a Claude Code account.
- **Routes**: rules that pick the agent for a prompt from who is asking and where from, and the
  guardrail agents to run around it.
- **Budgets**: token caps per agent, model, user or tenant, per day or month.
- **Workflow agent executions**: a page to inspect and operate the workflow worker's executions
  (EventConductor `AGENT` steps).

See [Catalogues](/catalogues/) for every field.

## How Baton resolves a chat request

When a prompt arrives at `POST /ai/api/agent/stream`, the agent runtime:

1. Verifies the caller's bearer token and reads the caller's id (`sub`), roles and tenant.
2. Posts them to the control plane's `POST /internal/agents/resolve` with the request context:
   locale, current UI route, channel (header `X-Agent-Channel`) and default agent (header
   `X-Default-Agent`).
3. The control plane picks the agent (`ResolveByContextUseCase`): the enabled routes are tried in
   priority order and the first one that matches picks its target agent. If none matches, the
   request's default agent is used, and if the request names none, the catalogue default
   (`BATON_DEFAULT_AGENT_ID`, `assistant` by default).
4. It resolves that agent (`ResolveAgentConfigUseCase`): the model with its decrypted key, the
   enabled MCP servers, the enabled RAG sources and the enabled peer agents with their A2A URLs.
   Disabled or deleted references are dropped and reported as warnings. A missing, disabled or
   key-less model refuses the agent.
5. It checks the budgets for the agent, its model, the user and the tenant. A spent budget
   refuses the request.
6. It adds the input and output guardrails of the route that matched.

A refusal comes back as HTTP 409 with a sentence, and the agent runtime shows that sentence as the
answer. If the control plane cannot be reached, the agent runtime falls back to the last
configuration it resolved for the requested agent (or for the catalogue default).

The agent runtime then runs the input guardrails, opens a fresh connection to each MCP server,
turns each RAG source into a `search_<id>` tool and each peer into an `ask_<id>` tool, calls the
model, runs the output guardrails and reports the token usage to the control plane.

## What the Baton agent runtime returns

`POST /ai/api/agent/stream` takes `{"message": "...", "sessionId": "..."}` (optionally
`currentRoute`, `locale`, `menuContext`, `context`) and answers with server-sent events, each a
single `data:` payload:

- `{"event":"agent-status","detail":{"phase":"resolving|guardrails|connecting|thinking","text":"..."}}`
- `{"event":"conversation","detail":{"id","title","agentId","agentName","started"}}`: the saved
  conversation the message went to, once the agent is known.
- `{"event":"state","detail":{"fields":[…],"values":{…}}}`: the agent's state, for agents that
  declare one, at the start of the turn and after each change.
- `{"event":"agent-tool","detail":{"name":"...","server":"...","kind":"mcp|rag|a2a","phase":"start|end","ms":N}}`
- `{"event":"agent-delta","detail":{"text":"..."}}`: a piece of the answer. Not sent when the
  route has output guardrails: the answer is sent only after they checked it.
- `{"inputTokens":N,"outputTokens":M,"totalTokens":T}`: the conversation's usage so far, once, at the end.
- the final answer as plain text, last.

A failure is `{"event":"agent-error","detail":{"message":"..."}}`. The request may name a
`conversationId`; the conversation is saved on the server and the model is shown its last messages.
See [Conversations and state](/guides/conversations-and-state/).

## Where to go next

- [Quickstart](/guides/quickstart/): run Baton on one machine with Docker Compose.
- [Catalogues](/catalogues/): every catalogue and field.
- [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/): routes, guardrails, budgets and A2A between agents.
- [GitOps](/guides/gitops/): the catalogues as YAML in Git.
- [Security](/guides/security/): sign-in, roles, service token and production checklist.
- [EventConductor](/guides/eventconductor/): Baton agents in EventConductor workflows.
- [Configuration](/reference/configuration/): every environment variable.
