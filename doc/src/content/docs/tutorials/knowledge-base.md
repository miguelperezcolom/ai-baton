---
title: "Build a knowledge base for an agent"
description: "Combine RAG over documents with MCP tools over live data, so an agent answers from both."
---

"Knowledge base" usually means two different things. Baton handles each with a different tool.

| Kind of knowledge | Examples | Use |
|---|---|---|
| **Text**: explains how and why, changes slowly | Manuals, policies, FAQs, procedures, solved tickets | A **RAG source**: search by meaning, return the relevant passages. |
| **Data**: exact and current | Orders, customers, balances, stock, statuses | **MCP tools** over an API or database: ask for the exact record. |

Do not put data in RAG. A vector search returns *similar* text, not the *right* record, and the
copy goes stale the moment the data changes. Do not answer explanations from tools either. A
procedure lives in a document, not in a table.

A good support agent uses both. It searches the manual to learn how returns work, then calls
`get_order` to see whether *this* order can still be returned.

## 1. The text: a RAG source

1. Make sure an embedding model exists (**Models**; the quickstart seeds `embeddings`).
2. **RAG sources** → **New**: kind `PGVECTOR`, a JDBC connection URL, a collection (table) name,
   the embedding model, and `topK` (how many passages a search returns, 5 by default).
3. Write the **description** for the model: what is in the source and when to search it. It
   becomes the description of the agent's `search_<id>` tool.
4. Fill it: on the saved entry, **Ingest text** splits, embeds and stores pasted text. Repeat for
   each document.
5. Check it: **Try a query** searches exactly as the agent will.

Things to know:

- The collection must always be searched with the model it was embedded with. Changing the
  embedding model means re-ingesting everything into a new collection.
- Ingesting the same text twice stores it twice, and nothing in Baton deletes ingested text yet.
  Use a new collection to rebuild a source from scratch.
- Split big sources by topic (handbook, product manuals, past tickets). Each becomes its own tool
  with its own description, and the model chooses better between specific tools than inside one
  big one.

## 2. The data: MCP tools

Pick one:

- **The data already has an API.** Use [APIs as MCP](/tutorials/rest-api-as-tools/). Expose only
  the read operations the agent needs, with roles if needed. With `Forward caller`, the API applies
  each user's own permissions.
- **There is an MCP server for it.** Catalogue it in **MCP servers**.
- **Only a database.** Put a small read-only API or view in front of it rather than giving the
  model SQL. A database MCP server that runs model-written SQL is possible (catalogue it as an MCP
  server), but use a read-only database user restricted to a few views.

## 3. The agent

Give the agent both, and tell it how to use them:

```yaml
kind: agent
id: support-agent
name: Support assistant
llm: default-llm
rag: [returns-manual, solved-tickets]
mcp: [orders]
description: Answers customer support questions about orders and returns.
systemPrompt: |
  You help the support team.
  - For how things work (policies, procedures), search the manuals and quote what you used.
  - For anything about a specific order or customer, use the tools; never guess figures.
  - If neither the manuals nor the tools give the answer, say so.
```

Then check it in the chat. The panel shows each search and tool call as it happens, so you can
see whether the agent searched the right source.

## 4. Keep it governed

- Restrict who reaches the agent with a [route](/guides/routing-guardrails-budgets/).
- Add an output guardrail if answers must never contain certain data.
- Add a [budget](/guides/routing-guardrails-budgets/#baton-budgets): RAG passages make prompts
  bigger.

## Current limits

Today a RAG source is filled by pasting text in the console (or by your own job writing to the
pgvector table). Ingesting files, URLs or Git repositories directly is not available yet.
