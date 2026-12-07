---
title: "Agents"
description: "An agent: a system prompt, one model, MCP servers, RAG sources and peer agents."
---

## Agents catalogue

An agent is a system prompt, one model, and what it may reach.

| Field (YAML) | Meaning |
|---|---|
| `llmId` (`llm`) | The model it answers with. Required unless it runs on Claude Code. |
| `claudeCodeAccountId` (`claudeCode`) | Instead of a model: the [Claude Code account](/catalogues/claude-code-accounts/) it runs on. Only the account's owner may use the agent; its MCP servers, RAG sources and peers are ignored. |
| `systemPrompt` | Required. |
| `description` | What it does. Other agents read it to decide when to delegate to it, and it is the A2A Agent Card description. |
| `mcpIds` (`mcp`) | MCP servers it may call. |
| `ragIds` (`rag`) | RAG sources it may search. |
| `peerAgentIds` (`peers`) | Other agents it may call over A2A, each offered as an `ask_<id>` tool. Never itself. |
| `state` | Optional. Typed fields the agent keeps per conversation or per user, as YAML; the model reads them every turn and changes them with the `update_state` tool. Not for Claude Code agents. See [Conversations and state](/guides/conversations-and-state/#declaring-state). |
| `historyMessages` | Optional. How many of a conversation's last messages the model is shown (a question and its answer are two). Empty: the runtime's default, 20. |
| `outputSchema` | Optional JSON Schema. Used only by EventConductor workflows, and only when declared through GitOps (see [EventConductor](/guides/eventconductor/)). |

"Preview resolved configuration" resolves the agent exactly as the runtime would and lists what
was served and any warnings, without the key.


## Workflow agent executions page

Lists the workflow worker's executions (EventConductor `AGENT` steps) with their state and tokens.
It lets an operator load one, confirm the result of an uncertain tool call ("Confirm
reconciliation") or cancel an execution chain. The control plane forwards the operator's own token
to the worker at `BATON_WORKFLOW_WORKER_URL`. See [EventConductor](/guides/eventconductor/).
