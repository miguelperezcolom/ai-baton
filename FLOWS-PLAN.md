# Baton Flows — an n8n-style automation layer on Baton + EventConductor

Status: in progress on branch `feat/baton-flows`. Each phase ends green (`mvn verify`) in its own commit.

## Goal

Let a user build, in Baton's console, a visual flow such as "webhook arrives → triage agent →
call an operation of a catalogued API → branch → send an email", run it durably and see its
executions, without writing YAML. Baton keeps what it is good at (a governed catalogue of models,
agents, APIs and credentials); EventConductor keeps what it is good at (durable orchestration,
triggers, retries, sagas, the graph editor).

## What already exists (and is reused, not rebuilt)

| n8n concept | Already there |
|---|---|
| Engine, executions, retries, timeouts, branching, loops, sagas | EventConductor |
| Triggers: webhook, cron, domain events, file drop | EventConductor (`triggers`, `schedules`, webhook-gateway, trigger-files) |
| Nodes: HTTP, LLM, SQL, mail, files | EventConductor built-in workers (`HTTP_CALL`, `LLM_CALL`, ...) |
| AI Agent node | `AGENT` step → Baton's durable workflow worker |
| Visual editor | `eventconductor-workflow-graph` (Lit + elkjs): a full editor when `readOnly=false`, used today only by the IDE plugins |
| Credentials | Baton's encrypted API credentials (bearer, API key, basic, OAuth2 CC, WS-Security) |
| Integrations | Baton's APIs-as-MCP: any OpenAPI/WSDL operation |

## What is missing, and the decisions taken

1. **Deterministic calls to catalogued API operations (no LLM in the middle).**
   Decision: an *operations gateway* in `baton-api-mcp`: `POST /ops/{apiId}/{operation}` with the
   arguments as a JSON body; Baton adds the stored credential (REST or SOAP) and answers
   `{ok, status, body}`. A flow calls it with EventConductor's existing `HTTP_CALL` step through a
   named connection `baton` (OAuth2 client credentials). Why: no engine change; we inherit
   `HTTP_CALL`'s templated input, output mapping, retries, timeouts and idempotency header;
   secrets never leave Baton; SOAP works for free. Rejected: a new engine step type (≈18 engine
   files) and `ACTION` + task contracts (no per-step input/output mapping).
   Access: only callers with the new realm role `flow-runner`, plus the per-tool roles already on
   the API.

2. **Flows as a Baton catalogue.**
   Decision: a `flow` catalogue in the control plane (id, name, description, definition, enabled),
   editable in the console and declarable through GitOps (`kind: flow`). Publishing writes the
   definition as `<id>.ec.yaml` into a Git repository owned by the control plane (JGit, a volume)
   and asks EventConductor to re-import it (`POST /workflow/webhooks/generic`). EventConductor
   already imports from Git, so the engine needs no change, and every save is a commit (history
   and diff for free). Definitions are checked against EventConductor's JSON Schema (vendored)
   before they are published.

3. **The visual editor inside Baton's console.**
   Decision: embed `eventconductor-workflow-graph` (vendored bundle, version noted next to it) in a
   Mateu `Element` with `readonly=false`; its `value-changed` event is bound to a server action that
   keeps the draft; "Save & publish" stores and publishes it. Its agent picker points at a Baton
   endpoint listing the agents published for workflows.

4. **API operations as nodes.**
   Decision: an "Add API operation" action on the editor page (pick API → operation) that inserts an
   `HTTP_CALL` step pre-wired to the gateway, with the operation's parameters as an input template
   and the response mapped to a variable. No change to the graph component.

5. **Triggers, run and executions.**
   Decision: triggers stay in the definition (`triggers`, `schedules`), editable in the graph
   component's properties panel. "Run now" starts a process through EventConductor's processes
   API; executions are listed from it with a link to EventConductor's process view.

6. **A complete example and docs.**
   `deploy/compose`: the `baton` HTTP connection, the `flow-runner` Keycloak client, the flows
   repository mounted in EventConductor, and an example flow
   (webhook → `ticket-triage` agent → API operation → branch). `doc/src/content/docs/guides/flows.md`.

## Phases

| # | Phase | Deliverable | Status |
|---|---|---|---|
| 0 | Plan | This file | Done |
| 1 | Operations gateway | `POST /ops/{api}/{op}` in baton-api-mcp, role checks, tests, docs | Done |
| 2 | Flow catalogue + publication | Entity, migration, console CRUD, GitOps `kind: flow`, JGit repo, EC re-import, schema validation, tests | Done |
| 3 | Visual editor | Graph component (taken from the engine jar at build time), editor page, draft/save/publish, agent picker endpoint | Done |
| 4 | API operation nodes | "Add API operation" generating an `HTTP_CALL` through the gateway, arguments read from the spec, `Idempotency-Key` passed on | Done |
| 5 | Run & executions | Run now, recent runs, compose wiring (shared repo volume, webhook, Keycloak client, EC connection) | Done |
| 6 | Example + docs + PR | `support-to-helpdesk` in compose, `doc/src/content/docs/guides/flows.md`, README, draft PR | Done |

### Notes from building it

- Caddy needed no route: the editor component is served by the control plane (`/flows/`), and the
  agent picker is a console API (`/api/workflow-agents`) that accepts the console's token cookie for
  GETs only, because the component's `fetch` sends no header.
- Not verified: `docker compose up` of the whole overlay on the development machine (its ports
  were taken by other stacks). Every piece was verified against throwaway containers and an engine
  built from EventConductor's current source.
- For EventConductor (not changed here): a graph given a new definition without positions may
  draw steps on top of each other until Re-layout.

## Out of scope for this iteration

- Changing EventConductor itself (if a phase needs it, it goes to an EventConductor worktree as a
  separate PR, noted here).
- A node marketplace / community nodes. Integrations come from OpenAPI/WSDL instead.
- Multi-tenancy.
