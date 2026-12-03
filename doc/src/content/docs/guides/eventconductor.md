---
title: "EventConductor"
description: "Baton agents as AGENT steps of EventConductor business processes."
---

EventConductor is a workflow and saga engine. Its `AGENT` step calls an agent from Baton's
catalogue: the workflow gives the agent a task and explicit input, and gets back JSON that matches
the agent's output schema in a process variable. Baton's workflow worker runs the step durably: it
survives restarts, never repeats a model call it already paid for, and holds the process for review
when a tool call's effect is uncertain.

EventConductor's own guide for this step is "Agents in workflows" (`guides/workflow-agents`) in the
EventConductor documentation.

## Start Baton with EventConductor

From `deploy/compose`, after `cp .env.example .env`:

```bash
docker compose -f compose.yaml -f compose.eventconductor.yaml up --build
```

The overlay adds:

- `redpanda`: Kafka, reachable from the host at `localhost:19092`.
- `eventconductor`: the engine, `miguelperezcolom/orchestrator-standalone-app:2.42.1`
  (`EVENTCONDUCTOR_VERSION`), at http://localhost:8105, in Kafka mode with its own `eventconductor`
  database. Its REST API is open (`SECURITY_ENABLED: "false"`), for local use only.
- `workflows-repo`: turns `eventconductor/workflows` into a Git repository the engine imports its
  definitions from.
- `workflow-worker`: the `baton-agent` image with `SPRING_PROFILES_ACTIVE=workflow`, Baton's durable
  worker for the `AGENT` step, with its own `baton_workflow` database.

It also switches the control plane to GitOps from the directory `eventconductor/catalogue`
(mounted at `/catalogue`, read at startup and every 30 seconds) and sets
`BATON_LOCAL_LLM_API_KEY=ollama`, the variable the example model's `credentialEnv` names.

## Which Baton agents a workflow can call

Workflows can only call agents published for workflows. The control plane publishes, after each
GitOps sync that applied without any failed entry (`GitOpsWorkflowCataloguePublisher`), every agent
that:

- was declared through GitOps (console-created agents are never published), is enabled, and has an
  `outputSchema`: a JSON Schema (Draft 2020-12) with `type: object` and only local `$ref`s;
- names a model also declared through GitOps, enabled, with an `ANTHROPIC`, `OPENAI` or
  `OPENAI_COMPATIBLE` provider and a credential (from its `credentialEnv`, or else the stored one);
- names only MCP servers, RAG sources and peers that are also declared through GitOps and enabled.
  RAG sources must be `PGVECTOR` with an `OPENAI` or `OPENAI_COMPATIBLE` embedding model. Peers must
  have an `outputSchema` too.

An agent that breaks a rule is not published, and the log says "GitOps agent ... is not usable for
workflow publication". The published configuration comes from the YAML files, not from the
console: editing a published agent in the console changes chat, not workflows. A2A between workflow
agents is limited to two hops and refuses cycles.

## How the EventConductor engine reads Baton agents

The engine lists published agents at `GET /internal/workflow-agents` on the control plane, with a
client-credentials token. In the overlay:

```yaml
WORKFLOW_AGENTS_CATALOGUE_URL: http://control-plane:8110/internal/workflow-agents
WORKFLOW_AGENTS_TOKEN_URI: http://keycloak:8180/realms/baton/protocol/openid-connect/token
WORKFLOW_AGENTS_CLIENT_ID: workflow-agent-executor
WORKFLOW_AGENTS_CLIENT_SECRET: ${BATON_WORKFLOW_CLIENT_SECRET:-dev-workflow-agent-executor-secret}
```

Each entry carries the agent's id, name, description, MCP, RAG and peer ids, `outputSchema` and the
catalogue revision. The token must come from the `workflow-agent-executor` client and carry that
realm role and audience (see [Security](/guides/security/)). Definition import fails if the catalogue cannot be
read or an `AGENT` step names an agent that is not published.

## How the Baton workflow worker runs an AGENT step

1. The engine sends a `task-execution-requested` message with task `run-agent@1` on the Kafka topic
   `agent-calls` (`BATON_WORKFLOW_TOPIC`). Its only variable, `__agent`, holds the agent reference,
   task prompt, rendered input, capability selections, output variable and deadline.
2. The worker stores the request in its database, then asks the control plane to freeze a snapshot
   of the agent's published configuration for this invocation
   (`/internal/workflow-agent-executions/resolve`). Budgets are checked for every agent in the graph.
3. It runs the model with the task prompt and the input JSON, calling MCP tools, `search_<rag>`
   tools and `ask_<peer>` tools, up to `BATON_WORKFLOW_MAX_ROUNDS` model rounds (default 20) and
   `BATON_WORKFLOW_MAX_TOOL_CALLS` tool calls (default 50) per invocation chain. Token usage is
   reported to the control plane once per round and counts against budgets.
4. The final answer must be JSON valid against the `outputSchema`. The worker replies with a
   `task-status-changed` message on `upstream` (`BATON_WORKFLOW_REPLIES_TOPIC`) carrying the output
   variable, or an error (reported as `ERROR`, not retryable).

If a tool that is not marked read-only was dispatched and its outcome is unknown (for example the
worker restarted mid-call), the invocation goes to `REVIEW_REQUIRED` and the process is held. An
operator confirms the real result in the console (Workflow agent executions, "Confirm
reconciliation") or cancels the chain. The worker's settings are in
`baton-agent/src/main/resources/application-workflow.yaml` (see [Configuration](/reference/configuration/)).

## The Baton support-ticket example: the model

`deploy/compose/eventconductor/catalogue/llm-local.yaml` declares the model the workflow agent uses,
the same local Ollama model as the console's assistant:

```yaml
kind: llm
id: local-chat
name: Local chat model (Ollama)
provider: OPENAI_COMPATIBLE
model: qwen2.5:3b
baseUrl: http://ollama:11434
temperature: 0.0
maxTokens: 1024
credentialEnv: BATON_LOCAL_LLM_API_KEY
```

It is a separate entry from the seeded `default-llm` because workflow agents may only use models
declared through GitOps.

## The Baton support-ticket example: the agent

`deploy/compose/eventconductor/catalogue/agent-ticket-triage.yaml` declares the agent. It has an
`outputSchema`, so it is published to workflows:

```yaml
kind: agent
id: ticket-triage
name: Support ticket triage
llm: local-chat
description: Reads a customer support ticket and says what it is about, how urgent it is, and who should take it.
systemPrompt: |
  You triage customer support tickets for a software company.
  Read the ticket in the input and decide:
  - category: billing, technical, account or other
  - priority: low, normal, high or urgent (urgent only when the customer cannot work at all)
  - team: finance for billing, engineering for technical, support otherwise
  - summary: one sentence, in English, of what the customer needs
  Answer only with the JSON object.
outputSchema:
  type: object
  additionalProperties: false
  required: [category, priority, team, summary]
  properties:
    category:
      type: string
      enum: [billing, technical, account, other]
    priority:
      type: string
      enum: [low, normal, high, urgent]
    team:
      type: string
      enum: [finance, engineering, support]
    summary:
      type: string
```

## The Baton support-ticket example: the workflow

`deploy/compose/eventconductor/workflows/support-ticket.ec.yaml` triages a ticket with the agent and
ends `urgent` or `queued`:

```yaml
id: support-ticket
name: Triage a support ticket
steps:
  - id: start
    type: START
    name: Ticket received

  - id: triage
    type: AGENT
    name: Triage the ticket
    preconditionStepId: start
    timeout: PT5M
    retries: 0                                # an AGENT failure is final
    agent:
      ref: ticket-triage
      taskPrompt: "Triage this support ticket."
      input:
        ticketId: "${ticketId}"
        customer: "${customer}"
        subject: "${subject}"
        body: "${body}"
      outputVariable: triage

  - id: route
    type: CHOICE
    name: Urgent?
    preconditionStepId: triage

  - id: urgent
    type: END
    name: Urgent — page the on-call engineer
    preconditions:
      - stepId: route
        expression: "json:parse(triage).priority == 'urgent'"

  - id: queued
    type: END
    name: Queued for the team
    preconditions:
      - stepId: route                         # default branch
```

`agent.ref` names the published agent, `input` is rendered from process variables, and the agent's
JSON answer is stored in `triage`. `retries` must be 0 for an `AGENT` step.

## Running the Baton support-ticket example

Start a process:

```bash
curl -X POST http://localhost:8105/workflow/api/processes -H 'Content-Type: application/json' -d '{"definitionId":"support-ticket","businessKey":"TICKET-1001","variables":{"ticketId":"TICKET-1001","customer":"Acme Corp","subject":"Cannot log in since this morning","body":"None of our 40 users can log in since 8am, the login page returns an error 500. We cannot work at all."}}'
```

The answer (201) has the process `id`, also in the `Location` header. Read the process and its
steps with that id:

```bash
curl http://localhost:8105/workflow/api/processes/{id}
curl http://localhost:8105/workflow/api/processes/{id}/steps
```

In a real run of this example the process ended `COMPLETED` through the `urgent` step, with this
value in the `triage` variable (variables are stored as strings, so it is JSON text):

```json
{"category":"technical","priority":"urgent","summary":"All users unable to log in due to server error 500 since morning","team":"engineering"}
```

`/steps` lists each step execution; the `AGENT` step's entry has an `agent` object with its
`invocationId`. The same execution appears in Baton's console under Workflow agent executions,
with its state, tokens and frozen catalogue revision.

## Troubleshooting the Baton EventConductor integration

- The engine says the agent is unknown: check the control plane log for the GitOps summary line
  and for "is not usable for workflow publication". Publication needs a sync with 0 failed entries.
- An agent edited in the console behaves differently in a workflow: workflows use the published
  YAML, not the console's copy. Change the file.
- The step fails with a schema error: the model's answer was not JSON valid against
  `outputSchema`. Make the system prompt ask for the JSON object only, and lower the temperature.
- The process is paused with the invocation under review: a non-read-only tool call has an unknown
  outcome. Resolve it in Workflow agent executions.
