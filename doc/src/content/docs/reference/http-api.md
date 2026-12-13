---
title: "HTTP endpoints"
description: "Every HTTP endpoint the Baton services expose, who may call it and what for."
---

## Agent runtime (`baton-agent`, port 8095)

| Method and path | Caller | What it does |
|---|---|---|
| `POST /ai/api/agent/stream` | Signed-in users (bearer token) | Chat with server-sent events. Body `{"message","sessionId", "conversationId"?, "newConversation"?, "currentRoute"?, "locale"?, "menuContext"?, "context"?}`. Headers `X-Agent-Channel` and `X-Default-Agent` are optional. Events: [Architecture](/guides/architecture/#what-the-baton-agent-runtime-returns). |
| `POST /ai/api/agent/chat` | Signed-in users | The same, answered as plain text in one piece. The conversation it used is in the `X-Conversation-Id` header. |
| `GET /ai/api/conversations?agent=&archived=&before=&limit=` | The user, own token | Their saved conversations, newest first: `{items, next}`. See [Conversations and state](/guides/conversations-and-state/). |
| `GET /ai/api/conversations/{id}` | The user, own token | One conversation: `{conversation, messages, state}`. Someone else's is a 404. |
| `PATCH /ai/api/conversations/{id}` | The user, own token | `{"title"?, "archived"?}`. |
| `DELETE /ai/api/conversations/{id}` | The user, own token | Deletes it, with its messages and its conversation-scoped state. |
| `GET /ai/api/agents/{agentId}/memory` | The user, own token | What that agent keeps about them: `{agentId, values}`. |
| `DELETE /ai/api/agents/{agentId}/memory` | The user, own token | Forgets it. |
| `GET /a2a/{agentId}/.well-known/agent-card.json` | Anyone who can reach it | The agent's A2A Agent Card. |
| `POST /a2a/{agentId}` | Bearer token | A2A JSON-RPC (`message/send`). Used by peer agents; see [A2A](/guides/routing-guardrails-budgets/#a2a-between-baton-agents). |

With the `workflow` profile (the durable worker, port 8096) the same image serves
`POST /a2a/{agentId}` for EventConductor and the `/internal/workflow-agent-executions/**`
operations endpoints. See [EventConductor](/guides/eventconductor/).

## Control plane (`baton-control-plane`, port 8110)

| Method and path | Caller | What it does |
|---|---|---|
| `/` and the console pages | Users with `baton-admin` | The Mateu console. |
| `GET /api/workflow-agents` | Users with `baton-admin` (the flow editor) | The agents an `AGENT` step may call. Accepts the console's cookie, for `GET` only. |
| `GET /api/activity/events`, `?all=true` | Users with `baton-admin`; what they see is decided by `baton-claude-code` with their token | The [live Activity](/guides/agent-activity/#live-activity): `baton-claude-code`'s task event stream copied through (`text/event-stream`). Accepts the console's cookie, so a browser `EventSource` can open it. Its refusals (401, 403) are passed on; 502 when `baton-claude-code` cannot be reached. |
| `GET /api/activity/tasks/{account}/{id}/transcript`, `?limit=N` | Users with `baton-admin`; what they see is decided by `baton-claude-code` with their token | A task's [transcript](/guides/agent-activity/#conversation), read from `baton-claude-code` with the person's token. Its refusals (401, 403, 404) are passed on; 400 for a malformed account or task; 502 when `baton-claude-code` cannot be reached. |
| `POST /webhooks/github` | GitHub (HMAC `X-Hub-Signature-256`) | Triggers a GitOps sync. See [GitOps](/guides/gitops/#the-baton-gitops-webhook). |
| `POST /webhooks/github/autopilot/{account}` | GitHub (HMAC `X-Hub-Signature-256`, `BATON_GITHUB_AUTOPILOT_SECRET`) | An event for the account's [GitHub autopilot](/guides/github-autopilot/). The answer says what it made of it. |
| `POST /internal/agents/resolve` | Agent runtime (service token) | Picks and resolves the agent for a request: routes, budgets, guardrails. |
| `GET /internal/agents/default`, `GET /internal/agents/{id}/config`, `POST /internal/agents/{id}/resolve` | Agent runtime | One agent's configuration. |
| `POST /internal/rag/{ragId}/search` | Agent runtime | Embeds a query and searches a RAG source. |
| `POST /internal/usage` | Agent runtime | Records token usage. |
| `GET /internal/api-mcps`, `GET /internal/api-mcps/{id}` | `baton-api-mcp` | The APIs to serve, with their decrypted secrets. |
| `GET /internal/workflow-agents` | EventConductor | The agents published to workflows, with their output schemas. |
| `GET /internal/claude-code-accounts`, `GET /internal/claude-code-accounts/{id}` | `baton-claude-code` | The accounts with their decrypted tokens. 409 for one that cannot run (disabled, no token). |
| `GET /internal/flow-operations` | `baton-api-mcp` | What each enabled flow may call through the operations gateway: `{flowId: ["api/tool"]}`. |
| `/internal/workflow-agent-executions/**` | Workflow worker | Resolution, authorization, RAG and usage for workflow executions. |
| `/actuator/health/**`, `/actuator/prometheus` | Probes and metrics | |

Every `/internal/**` call must carry `X-Baton-Service-Token`. Never publish these paths: the
compose proxy answers 404 for them. See [Security](/guides/security/#the-baton-service-token).

## Claude Code runner (`baton-claude-code`, port 8120)

Internal: only the agent runtime calls it. Every call needs the caller's own bearer token, and
only the account's owner is let through.

| Method and path | What it does |
|---|---|
| `POST /accounts/{id}/turns` | One request to Claude Code. Body `{"conversation","message","systemPrompt"?}`. With `Accept: text/event-stream`, events `started`, `text`, `tool` (`{"name","summary"}`), `result` (`{"text","error","usage",…}`) or `error`; otherwise the whole answer as JSON. 401 without a valid token, 403 for anyone but the owner (or a service, unless the account allows it), 409 when the account cannot run or the conversation is busy, 503 when it cannot verify tokens. |
| `POST /accounts/{id}/conversations/{conversation}/cancel` | Stops the request running in that conversation. |
| `POST /accounts/{id}/tasks` | Queues a [background task](/catalogues/claude-code-accounts/#background-tasks). Body `{"message","model"?,"effort"?,"repository"?,"conversation"?,"systemPrompt"?,"agentId"?,"llmId"?,"llmModel"?}`: `model` and `effort` are Claude Code's for this task (an alias or model id; `low`…`max`), the account's when absent, 400 when not valid; `repository` (one of the account's, by URL or directory name) limits its work tree to that one; `llmId`/`llmModel` say what usage is counted against. 202 with the task (`model`, `effort`, `branch`, `repository`, `steps`) and `ahead`; owner only (never an activity administrator); 429 when the account has too many waiting. |
| `GET /accounts/{id}/tasks`, `GET /accounts/{id}/tasks/{task}` | The account's tasks, newest first, with `done`, `total`, `step`, `needsInput` and `question`; one task, also with its `result` and `history`. Each has `link` and `source` when it came from somewhere (an issue, a commit), null otherwise. Owner, or an activity administrator. |
| `GET /accounts/{id}/tasks/{task}/transcript?limit=N` | The task's [transcript](/guides/agent-activity/#conversation), its last `N` entries (300 by default, at most 2000), oldest first: `[{"at","run","kind","tool","text","error"}]`, `kind` one of `PROMPT`, `TEXT`, `TOOL`, `TOOL_RESULT`, `RESULT`, `FAILURE`. Secrets already taken out. Empty for a task from before transcripts. Owner, or an activity administrator. |
| `POST /accounts/{id}/tasks/{task}/cancel` | Cancels a waiting or paused task, or stops a running one. Owner, or an activity administrator. |
| `POST /accounts/{id}/tasks/{task}/pause` | Sets a waiting task aside, or stops a running one at its next safe point, keeping its conversation. 409 when it is already paused or has ended. Owner, or an activity administrator. |
| `POST /accounts/{id}/tasks/{task}/resume` | Body `{"message"?}`. Queues a paused or interrupted task again, to continue its conversation (told "Carry on where you left off." by default). 409 otherwise. Owner, or an activity administrator. |
| `POST /accounts/{id}/tasks/{task}/answer` | Body `{"message"}`. Answers the question a task ended with (`needsInput`); it is queued again to continue its conversation. 409 when it is not waiting for an answer. Owner only. |
| `DELETE /accounts/{id}/tasks/{task}` | Removes a task that has ended, and its work tree: `{"id","branch","kept":[…]}`, `kept` listing branches (or worktrees) left because they hold work found nowhere else. 409 when it has not ended. Owner only. |
| `GET /activity`, `GET /activity?all=true` | [Agent activity](/guides/agent-activity/): `{"user","admin","all","tasks":[…]}`, the caller's tasks across the accounts they own; with `all=true`, everyone's, for activity administrators only (403 otherwise). |
| `GET /activity/events`, `?all=true` | The caller's [task events](/guides/agent-activity/#live-activity) as server-sent events (event name = type, `data` = the event JSON, `id` = its `seq`), from when they connect; same rule as `GET /activity`, checked when it connects and applied to every event. A comment every 20 seconds keeps it open. |
| `GET /activity/version`, `?all=true` | `{"version"}`: the `seq` of the last event the caller would have seen; it moves when, and only when, something they see changed. Same rule. |
| `POST /internal/github/{account}` | A GitHub event for the account's [autopilot](/guides/github-autopilot/), passed on by the control plane's webhook once verified. Only with the service token (401 otherwise). 202 with what it did or why it ignored it; 409 when the account cannot run or does not clone the repository; 429 when its queue is full. |
| `POST /task-tools/{key}/mcp` | The MCP server of a running task's own tools (`report_progress`, `needs_input`). The key is the run's own and dies with it; 404 otherwise. Called by Claude Code, never by people. |
| `POST /accounts/{id}/login` | Starts the claude.ai sign-in for [Remote Control](/catalogues/claude-code-accounts/#remote-control): `{"url"}` to open. With body `{"code"}`, finishes it. Owner only: 403 for a service even when the account allows services. |
| `POST /accounts/{id}/logout` | Signs out and stops Remote Control. |
| `GET /accounts/{id}/remote` | `{"allowed","signedIn","state","url","since","lastOutput"}`; `state` is `OFF`, `STARTING`, `RUNNING`, `RESTARTING` or `FAILED`. |
| `POST /accounts/{id}/remote/start`, `POST /accounts/{id}/remote/stop` | Starts (202) or stops Remote Control. 409 when the account does not allow it or nobody signed in. |
| `POST /accounts/{id}/extensions` | Applies the account's [plugins and skills](/catalogues/claude-code-accounts/#plugins-and-skills) now: `{"problems":[…]}`. |
| `/actuator/health/**` | Readiness includes `claudeCli`: the CLI answers `--version`. |

## API MCP server (`baton-api-mcp`, port 8113)

| Path | What it serves |
|---|---|
| `/{apiId}/mcp` | The API as an MCP server over Streamable HTTP. |
| `/{apiId}/sse` and `/{apiId}/message` | The same over the older SSE transport. |
| `GET /ops` | The operations the caller may call, each with its `path` and `inputSchema`. Role `flow-runner`. |
| `POST /ops/{apiId}/{toolName}` | Calls one operation without a model: the [operations gateway](/catalogues/apis-as-mcp/#operations-gateway-the-same-tools-without-a-model), used by flows. Role `flow-runner` and header `X-Baton-Flow`. |
| `/actuator/health/**` | Readiness reports whether the catalogue could be read. |

Tools without required roles can be called by anyone who reaches the service. See
[Security](/guides/security/#baton-api-mcp-tool-authorization).
