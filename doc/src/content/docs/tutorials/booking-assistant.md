---
title: "A booking assistant with state"
description: "An agent that keeps the booking it is filling in as typed state, remembers each guest's language, and keeps its conversations on the server."
---

This tutorial builds a hotel booking assistant. It shows two things a plain chat agent does not
have:

- **State.** The booking being filled in (destination, dates, nights, guests, board) is kept as
  typed fields. The model reads them every turn and fills them in as the guest talks.
- **Saved conversations.** The guest can leave, come back from another tab or device, and go on.

It uses the [Quickstart](/guides/quickstart/) stack. See
[Conversations and state](/guides/conversations-and-state/) for the details behind each step.

## 1. Create the agent

Open **Agents** → **New**:

| Field | Value |
|---|---|
| New id | `booking-assistant` |
| Name | Booking assistant |
| Description | Helps guests book a hotel stay. |
| LLM | Default model |
| System prompt | You help guests book a hotel stay. Ask for what is missing, one question at a time. Whenever the guest tells you something about the booking, save it with update_state before answering. Answer in the guest's language. |

Then, in **State and memory**, declare the state, one field per line:

```yaml
destination: {type: string, description: City or hotel the guest wants}
checkIn:     {type: date}
nights:      {type: integer, min: 1, max: 30}
guests:      {type: integer, min: 1}
board:       {type: enum, values: [RO, BB, HB, FB]}
language:    {type: string, scope: user, description: The guest's preferred language}
```

`language` has `scope: user`. It is kept for the guest across all their conversations with this
agent, while the other fields belong to one conversation.

Save. A declaration that cannot work is refused with the field and the reason. For example,
`nights: {type: integer, min: 5, max: 3}` gives `state.nights: min 5 is greater than max 3`.

**History messages** can stay empty: the model is shown the conversation's last 20 messages.

## 2. Route people to it

Open **Routes** → **New**: id `bookings`, name Bookings, priority `5`, target agent
**Booking assistant**, and no conditions. Routes are tried from the lowest priority number, so
everyone now gets this agent. In a real setup, add a condition (a role, a channel or a route prefix)
instead. See [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/).

## 3. Talk to it

Open the chat panel (the speech-bubble icon in the menu). Above the input, a **State** card lists
the six fields, all empty (`—`). `language` is marked ★: it is kept for you across conversations.

Write "Hi! I'd like to stay in Palma for 4 nights, 2 guests. Please always answer in English."

While the model answers, it calls `update_state`. The card is updated as soon as the change is
saved, before the answer is finished. The runtime checks every value against the declaration. A
value that does not fit, such as `nights: 45`, changes nothing: the tool answers the model with
the field and the reason, so it can ask the guest again.

## 4. Leave and come back

- **Reload the page** and open the panel: it goes on with the same conversation.
- **New conversation** (the + button) starts another one. When it answers, the card shows the
  booking fields empty again but `language` still filled in: it belongs to you, not to the
  conversation.
- **Conversations** (the clock button) lists your conversations with this and other agents, newest
  first. Opening one shows its messages, and the next message continues it.

Each user sees only their own conversations. To erase one, delete it from the list. To erase what
the agent remembers about you (the `language` field), call
`DELETE /ai/api/agents/booking-assistant/memory`.

## 5. Or from code

```bash
TOKEN=...   # a token for the user, as in "Your first agent"
curl -N http://localhost:8480/ai/api/agent/stream \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"message":"Palma, 4 nights, 2 guests","sessionId":"tab-1"}'
```

The stream starts with a `conversation` event (its `id`) and a `state` event. Send the id back as
`conversationId` to go on with that conversation, or `"newConversation": true` to start another.
`GET /ai/api/conversations` lists your conversations.
