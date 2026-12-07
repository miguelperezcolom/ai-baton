---
title: "GitOps"
description: "Keep the catalogues as YAML in a Git repository or a directory."
---

The Baton control plane can read its catalogues from YAML files in a GitHub repository or a local
directory and reconcile them into the live catalogues. It is off by default
(`BATON_GITOPS_ENABLED=false`).

## Baton GitOps file format

One entry per file. Every file has a top-level `kind` that says which catalogue it belongs to:
`llm`, `mcp`, `apimcp`, `rag`, `agent`, `budget`, `route` or `flow`. Files must end in `.yaml` or `.yml`;
subdirectories are read too. The other fields are the entry's.

Common rules:

- `id` is required. `name` defaults to the id. `enabled` defaults to `true`.
- Enum values are upper case (`OPENAI_COMPATIBLE`, `STREAMABLE_HTTP`, `PGVECTOR`, `DAY`...).
- Unknown fields are ignored.
- References to other entries are ids and are not checked when the file is read: an agent that
  names something missing is served without it (or refused, for its model) when it is resolved.
- Secrets are never in the repository (see "Secrets in Baton GitOps").

## Baton GitOps llm example

```yaml
kind: llm
id: claude
name: Claude Sonnet
provider: ANTHROPIC          # ANTHROPIC, OPENAI, OPENAI_COMPATIBLE, BEDROCK, VERTEX
model: claude-sonnet-5-5
baseUrl:                     # empty for the provider's own endpoint; required for OPENAI_COMPATIBLE
temperature: 0.2             # 0 to 1
maxTokens: 4096              # at least 256
credentialEnv: ANTHROPIC_API_KEY
enabled: true
```

The same model paid for with [Anthropic workload identity](/catalogues/models/#anthropic-workload-identity)
instead of a key:

```yaml
kind: llm
id: claude
provider: ANTHROPIC
model: claude-sonnet-5-5
workloadIdentity:
  organizationId: 5f0c3a52-8a51-4a43-9d0e-6a1d2f6b9c11
  federationRuleId: fdrl_...
  workspaceId: wrkspc_...           # when the rule covers more than one workspace
  identityTokenFile: /var/run/secrets/anthropic/token   # the default
```

## Baton GitOps mcp example

```yaml
kind: mcp
id: crm
name: CRM
url: http://crm:8108
transport: SSE               # SSE or STREAMABLE_HTTP
timeoutSeconds: 60
callerToken: EXCHANGE        # FORWARD (default), EXCHANGE or NONE
tokenAudience: crm-mcp       # EXCHANGE: who the exchanged token is for
description: Customers, contracts and open tickets.
```

## Baton GitOps apimcp example

```yaml
kind: apimcp
id: orders
name: Orders API
apiKind: REST                # REST or SOAP; "kind" is taken by the file type
baseUrl: https://orders.example.com/v1
specUrl: https://orders.example.com/v1/openapi.json
description: The order management API.
auth:
  type: OAUTH2_CLIENT_CREDENTIALS
  tokenUrl: https://idp.example.com/realms/acme/protocol/openid-connect/token
  clientId: baton
  scope: orders.read orders.write
credentialEnv: ORDERS_CLIENT_SECRET
tools:
  - operation: GET /orders/{id}
    toolName: get_order
    description: Returns one order by its id, with its lines and status.
    requiredRoles: []
  - operation: POST /orders/{id}/cancel
    toolName: cancel_order
    description: Cancels an order that has not shipped yet.
    requiredRoles: [support]
  - operation: DELETE /orders/{id}
    toolName: delete_order
    exposed: false           # listed, not offered
```

A SOAP API with its WSDL inline instead of `specUrl`:

```yaml
kind: apimcp
id: legacy-orders
name: Legacy orders
apiKind: SOAP
auth: {type: WS_SECURITY, username: baton}
credentialEnv: LEGACY_ORDERS_PASSWORD
spec: |
  <?xml version="1.0" encoding="utf-8"?>
  <wsdl:definitions ...>
  </wsdl:definitions>
tools:
  - operation: OrdersSoap/GetOrder
    toolName: get_legacy_order
    description: Reads one order from the legacy system by its numeric id.
```

`auth` takes the fields of the [authentication table](/catalogues/apis-as-mcp/#authentication); absent means
`FROM_SPEC` for REST and `NONE` for SOAP. A tool is offered unless it says `exposed: false`.

If `tools` is absent, the tools already stored are left as they are. An explicit `tools: []`
exposes nothing, which makes the entry unusable.

## Baton GitOps rag example

```yaml
kind: rag
id: handbook
name: Employee handbook
store: PGVECTOR              # PGVECTOR, QDRANT, ELASTICSEARCH; "kind" is taken by the file type
connectionEnv: HANDBOOK_DB_URL
collection: handbook_vectors
embeddingLlmId: embeddings
topK: 5
description: HR policies, holidays and expenses. Search it for questions about company rules.
```

Give exactly one of `connectionUrl` (inline) or `connectionEnv` (the name of an environment variable
of the control plane holding the URL). Both or neither is an error. Prefer `connectionEnv` when the
URL carries a password.

## Baton GitOps agent example

```yaml
kind: agent
id: support-agent
name: Support assistant
llm: claude
mcp: [crm, orders]
rag: [handbook]
peers: [billing-agent]
description: Answers customer support questions using the CRM and the orders API.
systemPrompt: |
  You help the support team. Use the tools; when one fails, say which and what it answered.
enabled: true
```

An agent may also declare its `state` (typed fields it keeps per conversation or per user) and
`historyMessages` (how many of a conversation's last messages the model is shown):

```yaml
kind: agent
id: booking-assistant
name: Booking assistant
llm: claude
systemPrompt: |
  You help guests book a stay. Keep the booking in your state as you learn it.
historyMessages: 30
state:
  destination: {type: string, description: City or hotel the guest wants}
  checkIn:     {type: date}
  nights:      {type: integer, min: 1, max: 30}
  language:    {type: string, scope: user, description: The guest's preferred language}
```

See [Conversations and state](/guides/conversations-and-state/#declaring-state).

An agent may also have an `outputSchema` (a JSON Schema object), which publishes it to
EventConductor workflows. See [EventConductor](/guides/eventconductor/).

An agent can run on a Claude Code account instead of a model: `claudeCode: <account id>` in place
of `llm`. See [Claude Code accounts](/catalogues/claude-code-accounts/).

## Baton GitOps claudecode example

```yaml
kind: claudecode
id: anas-claude
name: Ana's Claude Code
owner: ana                        # the only user who may use it
tokenEnv: ANA_CLAUDE_CODE_TOKEN   # from `claude setup-token`
githubTokenEnv: ANA_GITHUB_TOKEN  # optional
repositories:
  - https://github.com/acme/shop.git
model: opus
permissionMode: ACCEPT_EDITS      # DEFAULT, ACCEPT_EDITS, PLAN, BYPASS_PERMISSIONS
allowedTools: [Read, Edit, Write, Glob, Grep, "Bash(git:*)", "Bash(mvn:*)"]
disallowedTools: ["Bash(rm:*)"]
maxTurns: 50
timeoutMinutes: 60
appendSystemPrompt: Commit on a branch, never on main.
allowServiceCallers: false
taskTimeoutMinutes: 480           # background tasks (/task)
maxConcurrentTasks: 3             # tasks at once, each in its own git worktree (default 2)
effort: high                      # --effort; a task may ask for another
notifyUrl: https://ntfy.sh/ana-claude-tasks
notifyEvents: [NEEDS_INPUT, DONE, FAILED]  # what the webhook is told (default: ended + needs input)
notifyEmail: ana@example.com
remoteControl: true               # claude.ai/code and the Claude app (/login, /remote on)
pluginMarketplaces: [anthropics/claude-code]
plugins: [code-review@claude-code-plugins]
skills:
  - https://github.com/acme/claude-skills.git
enabled: true
```

Accounts are deleted after the agents, so an agent removed in the same commit as its account
goes first.

## Baton GitOps budget and route examples

```yaml
kind: budget
id: support-monthly
name: Support agent, monthly
scope: AGENT                 # AGENT, LLM, USER, TENANT
subject: support-agent
period: MONTH                # DAY or MONTH, UTC
limitTokens: 5000000
```

```yaml
kind: route
id: support-agents
name: Support staff
priority: 10                 # default 100; lower is tried first
role: support
tenant:
locale:
routePrefix:
channel:
targetAgent: support-agent
inputGuardrails: [pii-guard]
outputGuardrails: []
guardrailFailure: CLOSED     # CLOSED (default) or OPEN
```

## Baton GitOps flow example

A flow (see [Flows](/guides/flows/)) carries an EventConductor workflow definition, inline as YAML or
as a string. Its `id` and `name` are the flow's.

```yaml
kind: flow
id: morning-report
name: Morning report
description: Every weekday at 8, the report agent writes the summary.
enabled: true
definition:
  cronExpression: "0 0 8 * * MON-FRI"
  steps:
    - id: start
      type: START
      name: Start
    - id: report
      type: AGENT
      name: Write the report
      preconditionStepId: start
      retries: 0
      agent:
        ref: daily-report
        taskPrompt: Summarise yesterday's tickets.
        input: {}
        outputVariable: report
    - id: end
      type: END
      name: Done
      preconditionStepId: report
```

## Secrets in Baton GitOps

The repository never holds a secret. Instead:

- `credentialEnv` (`llm`, `apimcp`) names an environment variable of the control plane. At each
  sync its value is encrypted and stored as the entry's credential. If the variable is unset or
  empty, the stored credential is left as it is (so a key pasted in the console survives).
- `connectionEnv` (`rag`) names an environment variable holding the connection URL. If it is
  unset, the entry fails to reconcile.

The values live in the control plane's environment (a Kubernetes Secret, a `.env` file), next to
`BATON_CRYPTO_KEY`.

## Reading Baton GitOps from GitHub

`BATON_GITOPS_SOURCE=github` (the default) reads a GitHub repository through the GitHub API: one
download of the branch's tarball per sync.

| Variable | Default | Meaning |
|---|---|---|
| `BATON_GITOPS_REPO` | | `owner/name`. |
| `BATON_GITOPS_BRANCH` | `main` | |
| `BATON_GITOPS_PATH` | `baton` | The directory that holds the YAML. |
| `BATON_GITOPS_GITHUB_TOKEN` | | Read access. Needed for a private repository; a public one works without. |
| `BATON_GITOPS_API_BASE` | `https://api.github.com` | For GitHub Enterprise. |
| `BATON_GITOPS_WEBHOOK_SECRET` | | Required for the webhook to accept a push. |

## The Baton GitOps webhook

Configure a GitHub webhook on the repository: payload URL `https://<control-plane>/webhooks/github`,
content type `application/json`, the same secret as `BATON_GITOPS_WEBHOOK_SECRET`, push events.

The endpoint (`POST /webhooks/github`) needs no token; it checks the `X-Hub-Signature-256` HMAC
against the secret. Without `BATON_GITOPS_WEBHOOK_SECRET` every call is refused with 401. A `ping`
answers `pong`, other events are ignored, and a `push` queues a reconcile and answers 202.

## Reading Baton GitOps from a directory

`BATON_GITOPS_SOURCE=directory` reads `BATON_GITOPS_DIRECTORY` on the control plane's file system:
a checkout, a mounted volume or a Kubernetes ConfigMap. The control plane fails to start if the
variable is not set. A directory has no webhook: it is read at startup and, with the poll on, at
every interval.

```bash
BATON_GITOPS_ENABLED=true
BATON_GITOPS_SOURCE=directory
BATON_GITOPS_DIRECTORY=/catalogue
BATON_GITOPS_POLL_ENABLED=true
BATON_GITOPS_POLL_MS=30000
```

## When Baton GitOps syncs

- At startup, once the control plane is ready (`BATON_GITOPS_SYNC_ON_STARTUP`, default `true`).
- On each GitHub push, through the webhook.
- Every `BATON_GITOPS_POLL_MS` milliseconds (default 300000) when `BATON_GITOPS_POLL_ENABLED=true`
  (default `false`).

Only one sync runs at a time; a sync triggered while one runs is skipped. A sync whose files equal
those of the last successful sync writes nothing. That memory is kept in memory only, so a restart
applies the repository once in full.

A console edit to a git-managed entry therefore lasts until the repository changes (or the control
plane restarts, or a sync has a failed entry, which makes the next sync apply everything again).

## Baton GitOps ownership rules

Git owns only what git created. The control plane records each entry a sync creates.

- An entry created by a sync is updated to match its file on each sync, and deleted when its file
  is removed.
- An entry created in the console is never touched. If a file declares an id the console already
  holds, the file is skipped with a warning ("Delete it in the console to let the repo own it").
- A git-managed entry deleted in the console is created again by the next sync that writes.

Upserts run models, MCP servers, APIs, RAG sources, agents, budgets, then routes; deletes run in the
reverse order, so an agent never points at a model already removed.

## Errors during a Baton GitOps sync

The read is all or nothing. One file that is not valid YAML, has no `kind`, has an unknown `kind`
or does not match its kind's fields fails the whole fetch, and nothing changes, so a typo can never
delete entries. GitHub errors (a wrong token, a missing branch) do the same. The log says which
file and why.

Once the files are read, entries are applied one by one: an entry that fails (for example an agent
whose model id does not exist) is logged and counted as failed, and the others still apply. Each
sync logs one summary line with created, updated, deleted, skipped and failed counts.

## Baton GitOps and the first-start seed

The first-start seed (see [Quickstart](/guides/quickstart/)) also runs with GitOps on, when the catalogues are
empty, and runs before the startup sync. What it creates (`default-llm`, `embeddings`,
`baton-docs`, `assistant`) is console-owned, so a repository file with one of those ids is skipped.
Set `BATON_SEED_ENABLED=false` when the repository should own everything.
