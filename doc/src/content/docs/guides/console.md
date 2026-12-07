---
title: "The console"
description: "A tour of the Baton console, the Mateu web application where the catalogues are edited."
---

The console is the control plane's web application. Every catalogue has a page with a list, and
a form to view, edit or create an entry. In the compose stack it is at http://localhost:8480. Users
need the `baton-admin` role (see [Security](/guides/security/)).

![Sign-in page](../../../assets/screenshots/login.jpg)

## Pages

| Page | What you do there |
|---|---|
| **Agents** | Create and edit agents: model, system prompt, MCP servers, RAG sources and peers. **Preview resolved configuration** shows what the runtime would get. |
| **Routes** | Decide which agent answers which users, and which guardrails run around it. |
| **Models** | LLM and embedding models, and their encrypted keys. |
| **MCP servers** | MCP servers your agents may use. **Test connection** probes them. |
| **APIs as MCP** | REST and SOAP APIs whose operations Baton serves as tools. |
| **RAG sources** | Vector store collections. **Ingest text** fills one; **Try a query** searches it. |
| **Budgets** | Token caps per agent, model, user or tenant. |
| **Activity** | Your agents' background work ([Claude Code tasks](/guides/agent-activity/)): a progress bar each, the ones that need you first; pause, resume, answer, cancel. |
| **Workflow executions** | The durable worker's runs of EventConductor `AGENT` steps. |
| Chat (speech bubble) | Talk to the agent that the routes pick for you. |

![The Agents list](../../../assets/screenshots/agents.jpg)

## Lists, views and forms

A list shows the entries, with search and the columns that matter. A disabled entry is listed but
not served. Clicking an entry opens its **view**. Actions that do something (test, import, ingest,
replace a credential) are in the ⋯ menu at the top. **Editar/Edit** opens the form, and
**Guardar/Save** stores it.

The right-hand index jumps between the form's sections.

![An agent's view](../../../assets/screenshots/agent.jpg)

![The APIs as MCP form](../../../assets/screenshots/api-form.jpg)

## Secrets in the console

Model keys, API secrets and RAG connection URLs are write-only. A form shows whether one is `set`
or `missing`, never the value. To change one, type it in its "new" field. For APIs, saving stores
a newly typed secret. For models, use **Replace credential**. An empty field always keeps the
stored value.

## Chat panel

The speech-bubble icon opens the assistant next to the current page. It talks to whatever agent
the [routes](/guides/routing-guardrails-budgets/) pick for you, and it sends the page you are on
as context. While the agent works, the panel shows its phases (resolving, guardrails, connecting,
thinking) and each tool or search it calls.

![The chat panel](../../../assets/screenshots/chat.jpg)

## Entries managed by GitOps

When [GitOps](/guides/gitops/) is on, entries declared in the repository are owned by it. Edit them
in the repository, not the console; the next sync would overwrite a console edit. Entries created
in the console stay console-owned.
