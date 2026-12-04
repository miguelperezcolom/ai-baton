# Baton flows

A flow is an automation: something starts it (a webhook, a schedule, an event, a call), and it runs
steps — Baton agents, operations of the APIs Baton catalogues, HTTP calls, branches, waits, human
tasks — durably, with retries, timeouts and compensation. Baton keeps the flows; EventConductor
runs them.

| What | Who |
|---|---|
| The flow: its definition, who changed it, whether it is on | Baton (console or GitOps) |
| Running it: triggers, processes, retries, history | EventConductor |
| Agent steps | Baton's durable workflow worker (see [eventconductor.md](eventconductor.md)) |
| API operation steps | Baton's operations gateway (see "Operations gateway" in [catalogues.md](catalogues.md)) |

## The Baton flows catalogue

| Field | Meaning |
|---|---|
| `id` | Lowercase letters, digits and dashes, starting with a letter. It is also the id of the workflow definition EventConductor runs. |
| `name` | Shown in the console; also the definition's name. |
| `description` | Free text. |
| definition | An EventConductor workflow definition (YAML or JSON): `triggers`, `schedules`/`cronExpression`, `steps`... Its own `id` and `name` are replaced by the flow's. Empty when creating starts from a start step and an end step. |
| `enabled` | Enabled flows are published; a disabled flow is withdrawn (EventConductor archives it; running processes finish). |

The definition is checked against EventConductor's JSON Schema when it is saved, so a definition
the engine would refuse is refused in the console, with the reason. The schema is vendored in
`baton-control-plane/src/main/resources/eventconductor/` (see the README there for its version).

Each flow shows how its last publication went: the revision it was published at, or why it failed.

## The Baton flow editor

Flow editor (in the console's menu) is EventConductor's own graph component, editable: a palette
of step types, drag to place, links between steps, a properties panel per step, and a picker for
the Baton agents an AGENT step may call (those published for workflows, read from
`/api/workflow-agents` on the console's origin).

Choose a flow, Load, and edit it in the graph or in its YAML below it. The YAML is the one source of
truth in the page: every change made in the graph is written there; after typing in the YAML,
Redraw draws it. Save and publish checks the definition against EventConductor's schema, saves it
and publishes it; a definition the engine would refuse is not saved and the page says why.

The component is not copied into this repository: the build takes it from the released
EventConductor engine jar (`io.mateu.workflow:workflow-engine:${eventconductor.version}`, in the
root `pom.xml`) and serves it at `/flows/workflow-graph.js`. Keep that version equal to the
engine's (`EVENTCONDUCTOR_VERSION` in `deploy/compose`).

## How Baton publishes flows to EventConductor

After every change to the catalogue (and once at startup) the control plane publishes the whole
set:

1. Every enabled flow is written as `<id>.ec.yaml` at the root of a Git repository the control plane
   owns (`BATON_FLOWS_REPOSITORY`, created on first use, branch `BATON_FLOWS_BRANCH`, default
   `main`); the file of a flow that was deleted or disabled is removed. Other files are left alone.
2. If anything changed, it is committed (author `Baton`, a message naming the flows added, updated
   and withdrawn). Every publication is a commit, so the repository is the history of the flows.
3. EventConductor is asked to re-import: `POST {BATON_FLOWS_EVENTCONDUCTOR_URL}/workflow/webhooks/generic`
   with `X-Webhook-Token: {BATON_FLOWS_EVENTCONDUCTOR_WEBHOOK_TOKEN}` (the engine's
   `workflow.git-import.webhook-secret`). The engine re-imports in the background and archives the
   definitions whose file is gone.

EventConductor must import that repository: mount it into the engine and add it as a Git import
source, for example `WORKFLOW_GITIMPORT_REPOSITORIES_1_URL=file:///baton-flows` and
`WORKFLOW_GITIMPORT_REPOSITORIES_1_BRANCH=main`.

If the engine cannot be told, the commit stands and the flow says so; the engine picks the change
up at its next import or restart. If the repository cannot be written, nothing is published and
every enabled flow shows the error; the next change (or a restart) publishes again, in full.

| Setting | Default | Meaning |
|---|---|---|
| `BATON_FLOWS_REPOSITORY` | `${java.io.tmpdir}/baton-flows` | The flows repository. Put it on a volume. |
| `BATON_FLOWS_BRANCH` | `main` | Its branch. |
| `BATON_FLOWS_EVENTCONDUCTOR_URL` | (none) | The engine, e.g. `http://eventconductor:8105`. Unset, flows are only committed. |
| `BATON_FLOWS_EVENTCONDUCTOR_WEBHOOK_TOKEN` | (none) | The engine's webhook secret. |

## Baton flows in GitOps

`kind: flow`, see [gitops.md](gitops.md). A flow declared in the repository follows the same
ownership rules as every other entry.
