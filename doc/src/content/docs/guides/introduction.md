---
title: "Introduction"
description: "What Baton is, the problems it solves, and its main ideas."
---

Baton is an open-source platform to **govern and run AI agents**. It is written in Java 21 with
Spring Boot 4 and Spring AI 2. Its console is built with [Mateu](https://github.com/miguelperezcolom/mateu),
and it integrates with [EventConductor](https://github.com/miguelperezcolom/eventconductor) for
agents that run inside business processes.

## The problem

When teams build agents in code, the same questions come back for every agent:

- Which model does it use, and where is the key kept?
- Which tools and data may it reach, and on whose behalf?
- Who may talk to it? What happens when it says something it should not?
- How much does it cost, and how do we stop it spending more than we agreed?
- How do we put it inside a real business process that has to survive restarts and failures?

Every agent answers these questions in its own way, so the answers end up in many places. Baton
answers them once, in one control plane, for every agent.

## The main ideas

**Agents are catalogue entries, not code.** An agent is a system prompt, one model, and the
MCP servers, RAG sources and peer agents it may use. The agent runtime asks the control plane for
the agent's configuration on every prompt, so a change applies to the next prompt.

**Tools are MCP.** An agent's tools come from MCP servers: ones you already run, and ones Baton
builds for you from existing REST and SOAP APIs ("APIs as MCP"). Knowledge comes from RAG
sources, which an agent sees as search tools.

**Governance sits around the agent, not inside it.** Routes pick the agent for each request from
who is asking and where from. Guardrail agents check input and output. Budgets cap tokens.
Credentials are encrypted, and every service checks the caller's token itself.

**Declarative when you want it.** Everything you can do in the console can also be kept as YAML in
Git ([GitOps](/guides/gitops/)), reviewed in pull requests and applied automatically.

**Durable when it matters.** Agents that return structured JSON can be steps of EventConductor
workflows. A durable worker runs them with retries and an audit trail, and the process branches on
the answer.

## Who it is for

- Platform teams that offer agents to several products and need one place to control them.
- Java/Spring shops that want agents next to their existing services, identity provider and
  databases, not in a separate SaaS.
- Teams that already have REST or SOAP APIs and want agents to use them safely, without writing an
  MCP server for each.

## What is in the box

| Piece | What it does |
|---|---|
| Control plane | The console and the catalogues, GitOps, usage and budgets. |
| Agent runtime | Chat with streaming, A2A between agents, and the durable worker for EventConductor. |
| API MCP server | Serves catalogued REST and SOAP APIs as MCP servers. |
| Claude Code runner | Optional. Runs Claude Code with a person's own Claude subscription, for chat and background tasks. |
| Compose stack | PostgreSQL with pgvector, Keycloak, Ollama, Caddy, and optionally EventConductor. |

Next: the [Quickstart](/guides/quickstart/), [Architecture](/guides/architecture/) for how a
request flows through these pieces, or [Baton compared](/guides/comparison/) for how it relates to
AI gateways, MCP gateways, agent builders and cloud agent platforms.

## Status

Baton is young (0.x). The catalogue formats and settings may still change between minor versions.
