# Stateful chat — saved conversations and agent state

Status: plan, branch `feat/stateful-chat` (based on `feat/claude-code-runner`).

## Goal

Today a chat is stateless on the server. The browser's chat panel keeps the messages; the agent
runtime keeps the last five exchanges per browser tab in memory, lost on a restart, not shared
between replicas, invisible to anyone. Two things are wanted:

1. **Saved conversations.** A conversation lives on the server. Its owner lists their
   conversations, opens one from another tab or device, and goes on where it was.
2. **Agent state.** An agent declares the state it works with (the booking being filled in, the
   user's preferences), as typed fields. The model reads it every turn and changes it through a
   tool; every change is validated against the declaration, saved and shown. Each field lasts
   either for the conversation or for the user (across their conversations with that agent).

## Decisions

1. **The agent runtime owns conversations and state**, in a schema of its own (`baton_agent`,
   created if missing, in the same PostgreSQL database in compose; any PostgreSQL elsewhere), with
   Flyway migrations under `db/agent`. Without a database configured it keeps them in memory, as today, so a
   single dev instance still runs with nothing to set up.
   - Rejected: storing them in the control plane. It is the catalogue's service; the chat's data
     path should not depend on it per message, and the volumes differ by orders of magnitude.

2. **A conversation has its own id, apart from the tab's session id.**
   - The chat request gains `conversationId`. Without one, the runtime creates a conversation and
     says so: an SSE event `conversation` (`{"id","title"}`) first on the stream, and the header
     `X-Conversation-Id` on `/chat`.
   - The tab's `sessionId` keeps its other jobs (menu context, agent channel).
   - A conversation belongs to the caller who started it (`sub`, with `preferred_username` kept
     for display). Nobody else can read it, continue it or see it listed: 404, not 403.
   - Each conversation is with one agent. The agent is recorded at its first message, and a later
     message routed to another agent starts a new conversation (said in the stream) rather than
     mixing two agents' histories.

3. **What the model sees** is the last `historyMessages` messages of the conversation (per agent,
   default 20, as today's 5 exchanges ×2 doubled), plus the agent's state. Everything is kept;
   only the window sent changes. Summaries of older turns are out of scope for now.

4. **State is declared on the agent** (`state` in the catalogue and in YAML):

   ```yaml
   kind: agent
   id: booking-assistant
   state:
     destination: {type: string, description: City or hotel the guest wants}
     checkIn:     {type: date}
     nights:      {type: integer, min: 1, max: 30}
     guests:      {type: integer, min: 1}
     board:       {type: enum, values: [RO, BB, HB, FB]}
     confirmed:   {type: boolean}
     language:    {type: string, scope: user, description: The guest's preferred language}
   ```

   - Types: `string`, `integer`, `number`, `boolean`, `date`, `datetime`, `enum`, and `list` of
     one of those. Constraints: `min`/`max` (numbers, list size), `maxLength`, `values` (enum),
     `pattern` (string). `description` is what the model reads.
   - `scope`: `conversation` (default) or `user`. A user-scoped field is shared by all of that
     user's conversations with that agent: what the agent remembers about them.
   - In the console it is a YAML field in the agent form, validated on save (unknown type, bad
     constraint, more than 50 fields → refused with the line).

5. **How the model uses it.**
   - Each turn the system prompt gains a block with the declaration (names, types, descriptions)
     and the current values, both scopes.
   - One tool, `update_state`, whose JSON Schema is built from the declaration: every field
     optional, `null` clears one. The runtime validates; an invalid value comes back to the model
     as the tool's answer (which field, why), and nothing is saved.
   - No `get_state` tool: the current values are already in the prompt, and after an update the
     tool answers the new state.
   - Each change is kept in the conversation as a `state` entry (which fields, old → new) for audit,
     and sent to the chat as an SSE event `state` with the whole current state.
   - Claude Code agents: state is not offered in this version (a warning at resolution); their
     conversations are still saved.

6. **The owner can see and erase what is kept about them**: their conversations (rename, archive,
   delete) and the user-scoped state of each agent ("what this agent remembers about me", with
   forget). A deleted conversation is gone, with its state.

7. **Retention**: `BATON_CONVERSATION_RETENTION_DAYS` (default 180) after the last message; a daily
   job deletes older ones. User-scoped state is kept until the user forgets it or the agent's
   declaration drops the field.

8. **A2A**: a call with a `contextId` is a conversation of its caller, so a peer agent's state and
   history persist across calls in the same context. Guardrail calls are never saved.

9. **The chat panel** is Mateu's (`mateu-chat`), so the interface is a change in Mateu, usable by
   any Mateu app with an agent behind it:
   - `@AI(sse = …, conversations = "/ai/api/conversations")` turns it on.
   - The panel keeps the current `conversationId` per tab, sends it, and takes the one the
     `conversation` event gives.
   - A **New conversation** button, and a **History** list (title, agent, last message time) that
     opens one: its messages are loaded and shown, and the next message continues it.
   - The `state` event is shown as a small card above the input (field → value), collapsible.

## API (agent runtime, behind `/ai/**`, the caller's own token)

| Method and path | What it does |
|---|---|
| `GET /ai/api/conversations?agent=&archived=&cursor=` | The caller's conversations, newest first: `id, agentId, agentName, title, created, updated, messages, archived`. |
| `GET /ai/api/conversations/{id}` | One, with its messages (`role, text, created`, and `state` entries) and its current state. |
| `PATCH /ai/api/conversations/{id}` | `{"title"?, "archived"?}`. |
| `DELETE /ai/api/conversations/{id}` | Deletes it, its messages and its conversation-scoped state. |
| `GET /ai/api/agents/{agent}/memory` | The caller's user-scoped state for that agent. |
| `DELETE /ai/api/agents/{agent}/memory` | Forgets it. |

## Observability

- Spans: `update_state` is a tool call like any other (`execute_tool`), with outcome `invalid` when
  refused; conversation loads and saves are spans of their own under the prompt.
- Metrics: `baton_agent_conversations_created_total`, `baton_agent_state_updates_total{agent,outcome}`,
  `baton_agent_conversation_store_seconds{operation}`.
- Content (messages, state values) on spans only when content capture is on, as today.

## Phases (each green and in its own commit)

1. **Conversations, backend.** `ConversationRepository` (JDBC + in-memory), Flyway `db/agent`,
   compose schema `baton_agent`, `conversationId` in the chat request and the `conversation`
   event, history window from the store, the conversations API, ownership, retention job, tests.
2. **State declaration.** Agent `state` in the control plane: domain value with validation, the
   agent form's YAML field, GitOps manifest, resolution into `AgentConfig.state`, tests.
3. **State at runtime.** Prompt block, `update_state` tool and validation, saving both scopes,
   `state` entries and SSE event, memory API, A2A contexts, metrics, tests.
4. **Mateu chat panel** (mateu repository, its own PR and release): `conversations` in `@AI`,
   conversation id handling, New conversation, History, loading messages, the state card. Then
   Baton moves to that Mateu version and sets `conversations` on its console.
5. **Docs and an end-to-end run**: concepts page "Conversations and state", agents catalogue
   (`state`, `historyMessages`), HTTP API, GitOps, configuration (`BATON_AGENT_DB_*`,
   retention), a tutorial with a booking assistant, and a run through the console.
