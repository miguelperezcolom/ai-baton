---
title: "Routes, guardrails and budgets"
description: "Which agent answers whom, what is checked around it, how much it may spend, and A2A between agents."
---

Routes decide which agent answers a prompt. Guardrails are agents that check the text before and
after it. Budgets cap token spend. A2A lets agents call each other. All four are enforced by the
control plane when it resolves a prompt and by the agent runtime when it runs it.

## How a Baton route matches

A route has a `priority` and five optional conditions. An empty condition means "any"; a route
with several conditions matches only when all of them do (AND).

| Condition | Matches when |
|---|---|
| `role` | The caller's token has this role (read from `BATON_OIDC_ROLES_CLAIM`). |
| `tenant` | The caller's tenant claim (`BATON_OIDC_TENANT_CLAIM`, default `tenant`) equals it exactly. |
| `locale` | The request's `locale` equals it, ignoring case. |
| `routePrefix` | The request's UI route (`currentRoute`, or `context.url`) starts with it. |
| `channel` | The `X-Agent-Channel` header equals it, ignoring case. The console offers `data-plane`, `control-plane` and `front-office`; `a2a` is used for A2A calls. |

The enabled routes are tried from the lowest `priority` number up, and the first that matches
picks its target agent. Give a specific route a lower number than the general one it should beat,
and avoid two routes with the same priority: their order is not defined. A route with no
conditions is a catch-all.

When a request carries no `locale` or route, routes that require one do not match. The compose
proxy does not set `X-Agent-Channel`, so routes with a channel only match callers that send it.

## Which Baton agent answers when no route matches

1. The agent named in the request's `X-Default-Agent` header, if any.
2. Otherwise the catalogue default, `BATON_DEFAULT_AGENT_ID` (default `assistant`).

So a deployment with no routes sends every prompt to the default agent. The agent runtime also
asks the control plane for the default agent (`GET /internal/agents/default`) when it needs a
fallback configuration.

## Example Baton route

A route that sends people with the `support` role to a support agent, checks their input with a
PII guardrail first and fails closed:

```yaml
kind: route
id: support-agents
name: Support staff
priority: 10
role: support
targetAgent: support-agent
inputGuardrails: [pii-guard]
outputGuardrails: []
guardrailFailure: CLOSED
```

The target agent cannot also be one of its own route's guardrails.

## Baton guardrails

A route can name input guardrails (run on the user's text before the agent sees it) and output
guardrails (run on the agent's answer before the user sees it). Each guardrail is an ordinary
agent of the catalogue, called over A2A with the text alone, and must answer JSON:

```json
{"verdict": "ALLOW", "reason": "...", "text": "..."}
```

- `ALLOW`: the text goes on unchanged.
- `BLOCK`: stops there. A blocked input never reaches the agent; a blocked answer never reaches the
  user. The user sees "I cannot handle this request: <reason>" or "The answer has been withheld:
  <reason>".
- `REWRITE`: `text` replaces the text, and the next guardrail reads the new one.

Guardrails run in the order listed. The answer is read tolerantly: the first JSON object in it is
taken, the verdict is case-insensitive, and code fences or a sentence around it are ignored. A
guardrail gets no peer tools: it judges and does not delegate.

When a route has output guardrails, the stream sends no `agent-delta` events: the answer is sent
in one piece after the guardrails have read it.

## When a Baton guardrail fails

A guardrail fails when it is unreachable, returns an error, or answers something that is not a
verdict (a `REWRITE` without `text` counts). The route's `guardrailFailure` decides:

- `CLOSED` (the default): the text is blocked, and the reason names the guardrail.
- `OPEN`: the text passes, and a warning is logged.

A guardrail agent that is disabled or deleted is dropped from the route with a warning when the
prompt is resolved; it is not a failure.

## Example Baton guardrail agent

```yaml
kind: agent
id: pii-guard
name: PII guard
llm: default-llm
description: Blocks requests that contain card numbers or passwords.
systemPrompt: |
  You check a user's message before it reaches an assistant.
  If it contains a payment card number or a password, answer
  {"verdict":"BLOCK","reason":"it contains sensitive data"}.
  If it contains an e-mail address, answer
  {"verdict":"REWRITE","reason":"e-mail removed","text":"<the message with the address replaced by [email]>"}.
  Otherwise answer {"verdict":"ALLOW"}.
  Answer only with the JSON object.
```

## Baton budgets

A budget caps the tokens one subject may spend in a period.

| Field (YAML) | Meaning |
|---|---|
| `scope` | `AGENT`, `LLM`, `USER` or `TENANT`. |
| `subjectId` (`subject`) | The agent id, model id, user id or tenant the cap applies to. For `USER` this is the token's `sub` claim. |
| `period` | `DAY` (resets at midnight UTC) or `MONTH` (resets on the 1st, UTC). |
| `limitTokens` | The cap, in total tokens. `0` refuses every prompt for that subject. |

Before serving a prompt, the control plane checks every enabled budget whose scope and subject
match the request (the resolved agent, its model, the caller's `sub` and tenant). For each it sums
the total tokens spent since the start of the current window; if the sum is at or above the limit,
the prompt is refused with HTTP 409 and the user reads, for example: "Budget 'Daily per user' is
spent: 50210 of 50000 tokens this DAY for USER '...'. Try again after it resets."

A request is checked before it spends, so the prompt that crosses the limit is still served: the
overshoot is at most one prompt. Several budgets can apply to one prompt; the first one found spent
refuses it. Budgets are opt-in: nothing is capped until a budget exists.

```yaml
kind: budget
id: daily-per-user
name: Daily per user
scope: USER
subject: 6f1c2d3e-0000-4000-8000-000000000000
period: DAY
limitTokens: 50000
```

## How Baton records token usage

After every turn, the agent runtime reports the turn's input, output and total tokens, with the
agent, model, caller (`sub`, username, roles, tenant) and session, to the control plane
(`POST /internal/usage`). The report is sent in the background; a failure is logged and never
fails the prompt. A2A calls report usage for the agent that answered, with the original caller's
identity, so delegated work counts against the same person.

The control plane stores one row per report in the `token_usage` table, which budgets sum, and
increments the Prometheus counter `baton.tokens` (tags `agent`, `llm`, `type` = `input`/`output`),
exposed at `/actuator/prometheus`. The console has no usage screen: chart the counter instead.

Rows older than `BATON_USAGE_RETENTION_DAYS` (default 90, never less than 32, so a monthly window
is always complete) are deleted on the schedule `BATON_USAGE_PURGE_CRON` (default
`0 30 3 * * *`, daily at 03:30).

Workflow executions report usage too, once per model round; their `USER` subject is the workflow
worker's service account.

## A2A between Baton agents

Every agent in the catalogue is reachable over A2A (protocol version 0.3.0) from any agent-runtime
replica:

- Agent Card: `GET /a2a/{agentId}/.well-known/agent-card.json` (public).
- Messages: `POST /a2a/{agentId}`, JSON-RPC 2.0 `message/send` with text parts, plus up to 4
  inline images of 5 MB each. It needs a valid bearer token, which is the person the agent acts
  for. The answer is a `Message`. Streaming, tasks and push notifications are not supported.

An agent's `peers` are offered to its model as tools named `ask_<peerId>`, described by the peer's
name and description. The tool sends a self-contained message to the peer and returns its answer.
The caller's token goes along, so the peer's MCP servers see the same person and the peer's usage
is charged to them. An A2A call goes through the same budgets as a chat prompt; routing is skipped
because the agent is named.

## Baton A2A depth and timeout limits

- `BATON_A2A_MAX_DEPTH` (default 2): hops after a person's prompt. With 2, A may ask B and B may
  ask C; C gets no peer tools, and a call deeper than the limit is refused.
- A cycle (an agent already on the chain of calls) is refused, and the model is not offered a peer
  that is already on the chain.
- `BATON_A2A_TIMEOUT_SECONDS` (default 120): how long a call waits, including the other agent's
  whole turn.

Depth and chain travel in the headers `X-A2A-Depth` and `X-A2A-Chain`. A foreign client that sends
neither counts as depth 1.

Peer URLs are `BATON_AGENT_URL` (control plane) + `/a2a/{agentId}`. The agent runtime's own
`BATON_AGENT_URL` is the URL its Agent Cards announce; set both to the same address.

## Guardrails on A2A calls into Baton

A call that comes from outside the agents (no `X-A2A-Chain`) gets the guardrails of the first
enabled route that targets that agent and matches the caller with channel `a2a`. A route with no
channel also matches; a route with `locale` or `routePrefix` set never matches an A2A call. A
blocked A2A call is a JSON-RPC error (code -32053), not an answer. Calls between Baton agents
(peer tools) carry the chain and are not guarded again.
