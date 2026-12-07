---
title: "Conversations and state"
description: "Saved conversations a user can reopen from any device, and the typed state an agent keeps per conversation or per user."
---

The agent runtime keeps every chat on the server:

- **Conversations.** Each message belongs to a saved conversation. Its owner can list their
  conversations, open one from another tab or device and continue it.
- **State.** An agent can declare typed fields, such as the booking being filled in or the user's
  language. The model reads them every turn and changes them with a tool. Each change is checked
  against the declaration, saved and shown in the chat.

## Conversations

A conversation has its own id, separate from the browser tab's `sessionId`.

- **Starting one.** The chat request may carry `conversationId`. If it has none, the message
  continues the tab's last conversation. `"newConversation": true` starts a new one. The stream says
  which conversation it used, in a `conversation` event before the answer. `/ai/api/agent/chat`
  says it in the `X-Conversation-Id` header.
- **Owner.** A conversation belongs to the person who started it (the token's `sub`). Nobody else
  can read it, continue it or see it listed. For anyone else it is a 404.
- **One agent.** Each conversation is with one agent. If a later message is routed to another
  agent, it starts a new conversation and says so in the stream.
- **What the model is shown.** The model gets the conversation's last `historyMessages` messages
  (a question and its answer are two) plus the agent's state. The default is 20; an agent can set
  its own. All messages are kept, but only that window is sent.
- **When a turn fails.** The question is saved as the turn starts, and the answer when it ends. If
  the model fails or times out, or the user leaves, the conversation still shows the question, next
  to whatever the turn changed in the state.
- **A2A.** A call with a `contextId` is a conversation of its caller, so a peer agent keeps its
  history and state across the calls in one context. Guardrail calls are never saved.
- **Retention.** A conversation is deleted `BATON_CONVERSATION_RETENTION_DAYS` (default 180) after
  its last message.

Where they are kept: PostgreSQL when `BATON_AGENT_DB_URL` is set, in the agent runtime's own schema
(`baton_agent` in compose, created and migrated on start). Without it, the runtime keeps them in
memory: they are lost on a restart and not shared between replicas, which is enough for one
development instance. See [Configuration](/reference/configuration/#baton-agent-runtime).

## Declaring state

Declare an agent's state in its `state` field, as YAML. In the console it is a field of the agent
form; with GitOps it is a key of the agent's manifest.

```yaml
destination: {type: string, description: City or hotel the guest wants}
checkIn:     {type: date}
nights:      {type: integer, min: 1, max: 30}
guests:      {type: integer, min: 1}
board:       {type: enum, values: [RO, BB, HB, FB]}
confirmed:   {type: boolean}
language:    {type: string, scope: user, description: The guest's preferred language}
```

| Key | Meaning |
|---|---|
| `type` | `string`, `integer`, `number`, `boolean`, `date` (`2026-05-03`), `datetime` (with its offset, `2026-05-03T10:00:00+02:00`), `enum` or `list`. |
| `items` | For a `list`: the type of its items (any type but `list`). |
| `description` | What the model reads about the field. At most 500 characters. |
| `scope` | `conversation` (the default): the field belongs to the conversation. `user`: it is shared by all of that user's conversations with this agent, so it is what the agent remembers about them. |
| `min`, `max` | For numbers, the least and greatest value. For a list, its least and greatest size. |
| `maxLength` | For strings, and lists of strings. |
| `values` | For an `enum` or a list of enums: the allowed values. |
| `pattern` | For strings: a regular expression the value must match. |

A declaration with an unknown type, a bad constraint or more than 50 fields is refused on save,
with the field and the reason (for example `state.nights: min 5 is greater than max 3`).

State is not offered to agents that run on Claude Code. Their conversations are still saved.

## How the model uses it

- Each turn, the system prompt gains a **Your state** block with every field (type, description,
  scope) and its current value.
- The model has one tool, `update_state`. Its input schema is built from the declaration: every
  field is optional, and `null` clears one. The runtime checks the values. If one is invalid, the
  tool answers which field and why, and nothing changes. Otherwise it answers with the new state.
- Each change is kept in the conversation as a `STATE` entry (field, old value, new value), for the
  record. The model never sees these entries.
- The chat gets the whole state in a `state` event at the start of each turn and after each change:
  `{"event":"state","detail":{"fields":[{"name","type","scope","description"}],"values":{…}}}`.
- If a field is removed from the declaration, its value is hidden and then dropped.

## In the chat

The console's chat is Mateu's chat panel. It uses saved conversations when the app sets
`@AI(conversations = "/ai/api/conversations")` (see Mateu's
[AI docs](https://mateu.io/ai/#saved-conversations)):

- a **New conversation** button, and a **Conversations** list to open, continue or delete one;
- a reload continues the tab's conversation;
- the agent's **State** as a card, with user-scoped values marked.

## What a user can see and erase

Every call needs the user's own token and shows only what is theirs:

| Method and path | What it does |
|---|---|
| `GET /ai/api/conversations?agent=&archived=&before=&limit=` | Their conversations, newest first. `next` is the `before` of the next page. |
| `GET /ai/api/conversations/{id}` | One conversation, with its messages and its state. |
| `PATCH /ai/api/conversations/{id}` | `{"title"?, "archived"?}`. |
| `DELETE /ai/api/conversations/{id}` | Deletes it, its messages and its conversation-scoped state. |
| `GET /ai/api/agents/{agent}/memory` | What that agent keeps about them (its user-scoped state). |
| `DELETE /ai/api/agents/{agent}/memory` | Forgets it. |

User-scoped state is kept until the user forgets it or the agent's declaration drops the field.

## Metrics

| Metric | Tags |
|---|---|
| `baton_agent_conversations_created_total` | |
| `baton_agent_state_updates_total` | `agent`; `outcome`: `ok`, `unchanged` or `invalid` |
| `baton_agent_conversation_store_seconds` | `operation` (`find`, `create`, `history`, `append`, …); `outcome` |
