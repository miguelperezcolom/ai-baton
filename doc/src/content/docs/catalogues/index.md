---
title: "Catalogues"
description: "What Baton keeps in its catalogues, and the fields every entry has."
---

Everything an agent is made of lives in the control plane's catalogues, in its PostgreSQL
database. Each catalogue is a page in the console, and each can also be declared as YAML (see
[GitOps](/guides/gitops/); the YAML field names are given below where they differ from the console).


## Fields every Baton catalogue entry has

- **Id**: chosen when the entry is created ("New id" in the console) and fixed afterwards. Other
  entries refer to it, so renaming would break them.
- **Name**: required, for people.
- **Enabled**: a disabled entry stays in the catalogue and keeps its id, but it is left out of what
  the agents are served. Disable rather than delete when you might want it back.

References between catalogues are by id and are checked when an agent is resolved, not only when
it is saved: a disabled or deleted MCP server, RAG source or peer is dropped with a warning; a
missing or unusable model refuses the agent.


## The Baton catalogues

| Catalogue | What an entry is |
|---|---|
| [Models](/catalogues/models/) | An LLM or embedding model: provider, model id, options and an encrypted key. |
| [MCP servers](/catalogues/mcp-servers/) | An MCP server someone else runs, whose tools agents may use. |
| [Claude Code accounts](/catalogues/claude-code-accounts/) | A person's own Claude subscription, run as Claude Code on the server for the agents that use it. |
| [APIs as MCP](/catalogues/apis-as-mcp/) | A REST (OpenAPI) or SOAP (WSDL) API whose chosen operations Baton serves as MCP tools. |
| [RAG sources](/catalogues/rag-sources/) | A vector store collection an agent can search. |
| [Agents](/catalogues/agents/) | A system prompt, a model, and the tools, sources and peers it may use. |
| [Routes and budgets](/catalogues/routes-and-budgets/) | Which agent answers whom, and token caps. |
