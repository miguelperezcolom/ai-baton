---
title: "Your first agent"
description: "Create an agent in the console, give it to a group of users with a route, and talk to it."
---

This tutorial creates a small "travel policy" agent that answers from a document, and sends
everyone with a given role to it. It uses the [Quickstart](/guides/quickstart/) stack, so it runs
on the local model with no API key.

## 1. Check the model

Open **Models**. The first start created `default-llm` (the chat model) and `embeddings` (the
embedding model). Both should show `Usable` and credential `set`.

![The Models page with the seeded models](../../../assets/screenshots/models.jpg)

To use Claude or OpenAI instead, create a model with the provider and model id, save it, then type
the API key in **New api key** and use **Replace credential**. The key is encrypted and never shown
again.

## 2. Give it knowledge

Open **RAG sources** → **Nuevo/New**:

| Field | Value |
|---|---|
| New id | `travel-policy` |
| Name | Travel policy |
| Kind | `PGVECTOR` |
| Connection URL | `jdbc:postgresql://postgres:5432/baton?user=baton&password=baton` |
| Collection | `travel_policy_vectors` |
| Embedding LLM | `embeddings` |
| Description | Company travel policy: allowances, booking rules, expenses. Search it for any travel or expenses question. |

Save. Then, on the saved entry, use **Ingest text** and paste the policy text. Baton splits it,
embeds it and stores it. Use **Try a query** ("hotel allowance in Paris") to check that searching
finds the right passages.

The description matters. It is the description of the `search_travel-policy` tool that the model
reads when it decides whether to search.

## 3. Create the agent

Open **Agents** → **New**:

| Field | Value |
|---|---|
| New id | `travel-agent` |
| Name | Travel assistant |
| LLM | Default model |
| Description | Answers questions about the company travel policy. |
| System prompt | You answer questions about the company travel policy. Always search the policy first and quote the rule you used. If the policy does not say, say so. |
| RAG sources | Travel policy |

Save, then use **Preview resolved configuration**. It shows exactly what the runtime would get:
the model, the tools, and any warnings, such as a disabled source.

![An agent in the console](../../../assets/screenshots/agent.jpg)

## 4. Route people to it

Open **Routes** → **New**: id `travellers`, priority `10`, role `traveller`, target agent
`travel-agent`. People whose token carries the `traveller` role now get this agent. Everyone else
still gets the default `assistant`.

To try it as `dev`, either add the `traveller` realm role to `dev` in Keycloak
(http://localhost:8180, realm `baton`), or temporarily make `travel-agent` the agent of a route
with no conditions.

## 5. Talk to it

Open the chat panel (the speech-bubble icon in the menu) and ask "What is the hotel allowance in
Paris?". The panel shows the agent's steps (resolving, searching, thinking) and streams the answer.

![The chat panel](../../../assets/screenshots/chat.jpg)

The same agent is reachable from code:

```bash
curl -N http://localhost:8480/ai/api/agent/stream \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"message":"What is the hotel allowance in Paris?","sessionId":"demo-1"}'
```

The event stream is described in [Architecture](/guides/architecture/#what-the-baton-agent-runtime-returns).

## The same agent as YAML

With [GitOps](/guides/gitops/) on, these three files create the same setup:

```yaml
kind: rag
id: travel-policy
name: Travel policy
store: PGVECTOR
connectionEnv: TRAVEL_POLICY_DB_URL
collection: travel_policy_vectors
embeddingLlmId: embeddings
description: Company travel policy. Search it for any travel or expenses question.
```

```yaml
kind: agent
id: travel-agent
name: Travel assistant
llm: default-llm
rag: [travel-policy]
description: Answers questions about the company travel policy.
systemPrompt: |
  You answer questions about the company travel policy. Always search the policy first and quote
  the rule you used. If the policy does not say, say so.
```

```yaml
kind: route
id: travellers
name: Travellers
priority: 10
role: traveller
targetAgent: travel-agent
```

## Next

- Add a budget so the agent cannot spend more than you planned: [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/).
- Let it look up live data: [Expose a REST API as tools](/tutorials/rest-api-as-tools/).
