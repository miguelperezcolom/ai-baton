---
title: "Baton compared"
description: "How Baton relates to AI gateways, MCP gateways, low-code agent builders, cloud agent platforms and agent frameworks."
---

Baton overlaps with several kinds of product, and with none of them completely. This page says
what each kind does, where it meets Baton and where it does not, so you can pick the right tool or
combine them. Claims about other products come from their own documentation in December 2026.
Products change quickly: check their docs before you decide.

## What Baton is, in one paragraph

Baton is an open-source (Apache 2.0), self-hosted control plane to govern and run AI agents,
written in Java 21 with Spring Boot 4 and Spring AI 2. An agent is a catalogue entry: a system
prompt, one model, MCP servers, RAG sources and peer agents. Baton serves existing REST (OpenAPI)
and SOAP (WSDL) operations as MCP tools, searches pgvector collections, picks the agent for each
request from the caller's role, tenant, locale, UI route and channel, runs guardrail agents around
it, and caps tokens per agent, model, user or tenant. Credentials are encrypted, every service
verifies the caller's OIDC token, and the catalogues can be kept as YAML in Git. Agents talk over
A2A and can be durable steps of [EventConductor](/guides/eventconductor/) workflows. An optional
runner runs Claude Code with a person's own Claude subscription. Baton is young (0.x).

## AI gateways

**Examples:** [LiteLLM](https://github.com/BerriAI/litellm) (MIT, with a commercially licensed
`enterprise/` directory), [Portkey](https://github.com/Portkey-AI/gateway) (MIT gateway; its site
now presents it as Palo Alto Networks' Prisma AIRS AI Gateway),
[Kong AI Gateway](https://developer.konghq.com/ai-gateway/) (Kong Gateway is Apache 2.0; its RAG,
MCP proxy and advanced AI rate-limiting plugins are Enterprise),
[Cloudflare AI Gateway](https://developers.cloudflare.com/ai-gateway/) (managed only).

A gateway sits between applications and model providers. It gives one API for many providers,
with fallback, load balancing, rate limits, caching, spend tracking and guardrails.

- **Overlap.** Token or spend limits per key, team or user (LiteLLM; Kong Enterprise), guardrails,
  and, in LiteLLM and Kong Enterprise, OpenAPI operations as MCP tools. LiteLLM and Kong also
  handle A2A traffic.
- **Difference.** A gateway governs *calls to models*; applications still build their agents
  themselves. Baton governs *agents*: it holds the prompt, the tools and the knowledge, decides
  which agent answers whom, and runs it.
- **Where they are stronger.** Provider coverage, model fallback and load balancing (Baton gives
  each agent exactly one model), rate limiting (not in Baton's docs), cost-based limits (Baton
  counts tokens, not money), caching, usage dashboards (Baton exposes a Prometheus counter and has
  no usage screen), and managed offerings.
- **Together.** A Baton model of provider `OPENAI_COMPATIBLE` can point its base URL at a gateway,
  so Baton governs the agents and the gateway governs the model traffic.

## MCP gateways and registries

**Examples:** [Docker MCP Gateway](https://github.com/docker/mcp-gateway) (MIT),
[Microsoft MCP Gateway](https://github.com/microsoft/mcp-gateway) (MIT, Kubernetes, Entra ID),
[Obot](https://github.com/obot-platform/obot) (MIT; Enterprise features behind a licence key),
[IBM ContextForge](https://github.com/IBM/mcp-context-forge) (Apache 2.0),
[agentgateway](https://github.com/agentgateway/agentgateway) (Apache 2.0, Linux Foundation).

These put many MCP servers behind one governed endpoint: a catalogue or registry, authentication,
secrets, and sometimes isolation (Docker runs each server in a container).

- **Overlap.** Baton's MCP servers catalogue and its APIs as MCP. Obot, ContextForge and
  agentgateway also turn REST APIs into MCP tools; Obot keeps catalogues in Git; ContextForge and
  agentgateway handle A2A.
- **Difference.** They govern tools; they do not define or run agents. Baton covers tools as one
  part of an agent, adds SOAP services described by WSDL, and passes the caller's own token to
  each server (as it came, or exchanged for that server's audience, RFC 8693).
- **Where they are stronger.** Hosting and isolating third-party MCP servers (Baton only
  connects to servers someone else runs), public MCP registries, and, for Obot, an MCP-focused
  admin experience with SCIM provisioning.
- **Together.** A Baton agent can use any MCP server reachable over SSE or Streamable HTTP, so an
  MCP gateway's endpoints can be catalogued in Baton like any other server.

## Low-code agent builders

**Examples:** [Dify](https://github.com/langgenius/dify) (modified Apache 2.0: no multi-tenant
service without permission, frontend branding must stay),
[Flowise](https://github.com/FlowiseAI/Flowise) (Apache 2.0 with a commercially licensed
enterprise directory), [Langflow](https://github.com/langflow-ai/langflow) (MIT),
[n8n](https://github.com/n8n-io/n8n) (Sustainable Use License, "fair-code"; `.ee` files need an
Enterprise licence). All four are self-hostable and offer a cloud service.

These let people draw agents and workflows on a canvas, with knowledge bases, many integrations
and MCP on both sides (each documents MCP client and server support, in some form).

- **Overlap.** Agents made without code, RAG, tools from MCP and REST APIs, multi-agent setups.
  Langflow serves flows as A2A agents; n8n has a Guardrails node; Dify has content moderation.
  Baton's [flows](/guides/flows/) (automations drawn in EventConductor's graph editor) are closest
  to n8n, but they are on a branch that is not merged yet.
- **Difference.** Baton's agents are edited in forms, not drawn, and governance is central:
  routes per role, tenant, screen and channel, guardrail agents that fail closed by default,
  token budgets per user and tenant, and OIDC sign-in in the open-source edition. In Dify, Flowise
  and n8n, SSO is a paid feature; Langflow validates tokens from an external identity provider.
- **Where they are stronger.** A visual canvas, far larger communities, many more integrations
  (n8n lists over 2,000), more vector stores (Baton searches only pgvector), app templates, and
  maturity.

## Cloud agent platforms

**Examples:** [AWS Bedrock AgentCore](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/what-is-bedrock-agentcore.html)
(the older Bedrock Agents is now "Agents Classic", closed to new sign-ups),
[Gemini Enterprise Agent Platform](https://docs.cloud.google.com/gemini-enterprise-agent-platform/vertex-ai-name-changes)
(Google's April 2026 name for Vertex AI, with Agent Runtime, formerly Agent Engine),
[Microsoft Foundry Agent Service](https://learn.microsoft.com/en-us/azure/foundry/agents/overview)
and [Copilot Studio](https://learn.microsoft.com/en-us/microsoft-copilot-studio/). All are
proprietary managed services.

- **Overlap.** Almost every Baton capability has a counterpart: AgentCore Gateway turns APIs and
  OpenAPI specs into MCP tools, Foundry offers OpenAPI and MCP tools and A2A, Google's Agent
  Gateway governs MCP and A2A traffic with Model Armor guardrails, and all three have agent
  identity and registries.
- **Difference.** Baton runs on your own infrastructure with any OIDC provider, keeps its
  catalogues in your PostgreSQL and your Git, and is not tied to one cloud's identity or billing.
  Token budgets per user or tenant are built in; in Foundry, token quotas are set per project
  through the AI Gateway.
- **Where they are stronger.** Managed scaling and operations, long-running agent sessions
  (AgentCore: up to 8 hours, or 14 days on Instances), memory services, evaluations,
  observability, compliance programmes, model catalogues, and a low-code studio in Google's and
  Microsoft's offerings.

## Agent frameworks

**Examples:** [LangGraph](https://github.com/langchain-ai/langgraph) (MIT) with LangSmith
Deployment (its Agent Server, `langgraph-api`, is under the Elastic License 2.0 and needs a
licence key to self-host), [Spring AI](https://github.com/spring-projects/spring-ai)
(Apache 2.0), [Embabel](https://github.com/embabel/embabel-agent) (Apache 2.0, JVM),
[Kagent](https://github.com/kagent-dev/kagent) (Apache 2.0, a CNCF project on Kubernetes).

- **Overlap.** Baton is built on Spring AI, so it shares its model and MCP support. LangSmith's
  Agent Server exposes agents over MCP and A2A; LangGraph checkpoints execution durably; Spring AI
  and Embabel have guardrails; Embabel has per-process budgets. Kagent is the closest in spirit:
  agents declared as YAML (Kubernetes resources), managed with GitOps, using MCP and A2A.
- **Difference.** With a framework, each agent is code and each team answers the governance
  questions itself. Baton answers them once, outside the agents. Kagent targets Kubernetes
  operations; Baton targets business APIs, identity and processes.
- **Where they are stronger.** Full control over the agent's logic and state, graphs and
  planning beyond a single tool-calling loop, durable checkpointing inside the agent (Baton's
  durability lives in EventConductor's workflow, around the agent), and much larger ecosystems.

## Capabilities at a glance

This table reflects each product's documentation in **December 2026**. A group cell summarises
the products named above; "some" names the ones that document it. "–" means we did not find it
documented.

| Capability | Baton | AI gateways | MCP gateways | Low-code builders | Cloud platforms | Frameworks |
|---|---|---|---|---|---|---|
| Self-hosted, source available | yes (Apache 2.0) | yes, open-core (Cloudflare: no) | yes | yes (licences vary) | no | yes (LangSmith server: licence key) |
| Managed service | no | yes | – | yes | yes | LangSmith only |
| Agents as configuration (prompt, model, tools) | yes | no | no | yes (visual) | some (Foundry, Google, Copilot Studio) | code (Kagent: YAML) |
| Visual canvas | no (flows: unmerged branch) | no | no | yes | some (Google, Copilot Studio) | LangSmith Studio |
| Several model providers | yes (3 provider types) | yes | – | yes | yes | yes |
| Model fallback and load balancing | no | yes | – | – | – | – |
| REST/OpenAPI operations as tools | yes, as MCP | some (LiteLLM, Kong Enterprise) | some (Obot, ContextForge, agentgateway) | yes, as tools | yes | in code |
| RAG built in | yes (pgvector) | some (LiteLLM, Kong Enterprise) | – | yes | yes | Spring AI, Embabel |
| A2A | yes (0.3.0, no streaming or tasks) | some (LiteLLM, Kong) | some (ContextForge, agentgateway) | some (Langflow) | yes | some (LangSmith; Embabel incubating) |
| Guardrails | yes (guardrail agents) | yes | some (agentgateway; Docker: hooks) | partial (Dify, n8n) | yes | Spring AI, Embabel |
| Token budgets per user or tenant | yes | yes (Kong: Enterprise) | – | – | partial (Foundry: per project) | partial (Embabel: per process) |
| OIDC sign-in in the free edition | yes | partial (LiteLLM: up to 5 users) | partial | partial (Langflow); paid in Dify, Flowise, n8n | yes (cloud identity) | partial (LangSmith: custom handlers) |
| Configuration in Git | yes | yes (LiteLLM, Kong) | some (Obot) | partial (Dify export; n8n paid) | partial (Foundry, Copilot Studio) | yes (code) |
| Durable workflow steps | yes, via EventConductor | – | – | partial (Langflow: A2A tasks) | partial (AgentCore: long sessions) | LangGraph |

## When Baton fits

- You want agents as **configuration** that platform teams review, with one place to answer
  who may use which agent, with which tools and data, at what token cost.
- You must **self-host** with an open-source licence and your own OIDC provider (for example
  Keycloak), and want SSO and role checks without a paid edition.
- You have **REST or SOAP APIs** and want agents to call chosen operations safely, with the
  caller's identity passed through, without writing an MCP server for each.
- You run on the **JVM** and want agents next to your Spring services and PostgreSQL.
- Agents must be **steps of business processes** that survive restarts (with EventConductor).
- People want to reach **their own Claude Code** on a server, under the same sign-in and audit.

## When something else fits

- You only need to **govern model traffic** from existing apps: an AI gateway.
- You mainly need to **host and govern many MCP servers**: an MCP gateway.
- **Non-developers** will build agents and automations on a canvas, or you need hundreds of
  ready-made integrations: a low-code builder.
- You are committed to **one cloud** and want managed scaling, memory, evaluations and
  compliance: that cloud's agent platform.
- Your agents need **custom control flow** or planning: a framework (LangGraph, Spring AI,
  Embabel), possibly with Baton in front for routing, tools and budgets.
- You need a **mature product** with a large community: Baton is 0.x, and its catalogue formats
  may still change between minor versions.

These choices are not exclusive. Baton can use a gateway as its model endpoint, catalogue an MCP
gateway's servers, expose its agents to other platforms over A2A, and serve its catalogued APIs to any MCP client.
