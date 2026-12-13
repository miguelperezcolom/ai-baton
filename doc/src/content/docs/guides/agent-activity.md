---
title: "Agent activity"
description: "See which of your agents are working, how far along they are and what they are doing; pause them, resume them and answer them."
---

Agent activity is where you watch the work your agents do on their own. In this release that is
the [background tasks](/catalogues/claude-code-accounts/#background-tasks) of your Claude Code
accounts: the `/task` you leave running after you close the chat.

Open **Activity** in the console. At the top, one row per task with a progress bar, its state, the
step it is on and how long it has been going; the ones that **need you** come first, highlighted.
Below, the chosen task's details: its model, effort and branch, its current tool and the last
ones, its result or its question, what it cost, its history, and the buttons **Pause**,
**Resume**, **Answer**, **Cancel** and **Remove**. The page keeps itself up to date (see
[Live activity](#live-activity)).

The same is in the chat with a Claude Code agent: `/tasks`, `/pause <id>`, `/resume <id>
[instruction]`, `/answer <id> <answer>`, `/cancel <id>` and `/remove <id>`.

## New task

**New task**, at the bottom of the page, asks for a task without opening a chat: choose one of your
Claude Code accounts, optionally one of its repositories (it is chosen for you when the account has
only one; empty means all of them), the model and effort (they start as the account's), and say
what to do. It is queued exactly as `/task` in the chat queues it, with your own token, so the same
rules, notifications and progress apply, and the page shows it at once.

Only your own accounts are offered, and `baton-claude-code` checks it again: asking a task of
someone else's Claude Code is refused, activity administrators included.

## Progress

A task's Claude Code is given two tools of its own and a paragraph of system prompt saying when to
use them:

- `report_progress(done, total, step, steps)`: **before any work**, with a short plan of 1 to 10
  steps (even for a small task): `done=0`, the `total`, the `steps` by name and the first `step`;
  again each time a step finishes; and with the new `steps` if the plan changes. `steps` is
  optional after the first call;
- `needs_input(question)`: when it cannot go on without a decision only you can make.

Baton reads both from Claude Code's own output as they happen. When Claude Code keeps a task list
of its own (`TodoWrite`, or `TaskCreate` and `TaskUpdate`), that is read too, at no cost; the CLI
version the image installs does not offer them to `claude -p`, which is why the tools exist.

A task with no plan yet shows a moving bar while it runs. When it finishes the bar is full. When
the plan names its steps, the details show them as a checklist: ✅ done, ▶ the one it is on, ◻ still
to do (in the chat, `/tasks <id>`). A plan read from Claude Code's own task list is shown the same way.

## Pause and resume

**Pause** stops a running task at its next safe point: when no tool is at work, so a build or a
file write is never cut in half (after `BATON_CLAUDE_CODE_TASK_PAUSE_WAIT`, two minutes by default,
it stops anyway). Its Claude Code conversation is kept as it was. A task still waiting in the queue
is simply set aside.

**Resume** puts it back at the end of its account's queue. Its next run continues the same
conversation, with its whole history, in its own work tree and on its own branch, told "Carry on
where you left off.", or what you write in the message box (in the chat, `/resume <id>
<instruction>`). A task *interrupted* by a restart is resumed the same way.

The queue's rule does not change: up to the account's `maxConcurrentTasks` run at once (each in a
[work tree of its own](/catalogues/claude-code-accounts/#parallel-tasks)), and the rest start in
the order they were queued or resumed.

## Needs you

A task needs you when it ended with a question for you: it called `needs_input`, or its final
answer ends on a question. Only the last paragraph counts, and only when it ends with a question
mark, so a "needs you" is not raised for nothing. The account's webhook and email are told, as when a
task ends.

Write the answer and press **Answer** (or `/answer <id> <answer>`): the task runs again in the same
conversation, told your answer.

## Conversation

Every task keeps a transcript of what it was told, what it wrote and what it did, run after run:

- **told**: what each run started with: the task's message, your answer, or the resume instruction;
- **said**: what Claude Code wrote along the way;
- **used** / **tool result**: each tool it called, and what the tool gave back (cut to 2000
  characters, and to 600 on the page);
- **answered** / **failed**: how each run ended.

The **Conversation** section shows the chosen task's last 300 entries, newest first. A task that
came from somewhere (an issue or a pushed spec, for the [GitHub autopilot](/guides/github-autopilot/))
links to it in its details: **From issue owner/repo#7**.

Secrets are taken out before anything is written: the account's Claude Code and GitHub tokens, and
anything that looks like a credential (Anthropic keys, GitHub tokens, AWS access key ids, Slack
tokens, bearer tokens, private key blocks) becomes `[redacted]`. The transcript sits next to the task,
`{workspaces}/{account}/tasks/{id}.transcript.jsonl`, one JSON line per entry, only ever appended to.
It goes when the task is removed, and on its own after
`BATON_CLAUDE_CODE_TRANSCRIPT_RETENTION_DAYS` (90) days without a new entry. Whoever may see the task
may read it: `GET /accounts/{account}/tasks/{id}/transcript` on `baton-claude-code`, or
`GET /api/activity/tasks/{account}/{id}/transcript` on the control plane. Tasks from before this
have no transcript.

## Remove

**Remove** (or `/remove <id>`) deletes a task that has ended (done, failed, cancelled or
interrupted), and its work tree; cancel a running or paused one first. What it left uncommitted is
committed to its branch, and the branch is kept while it holds commits found on no other branch:
the message says which. Its transcript goes with it. It is the owner's alone.

## Live activity

Everything that happens to a task is an **event**, published by `baton-claude-code` from the one
place a task changes:

| Event | When | Also carries |
|---|---|---|
| `QUEUED` | Asked for | |
| `STARTED` | A run begins | |
| `PROGRESS` | Its plan or its step changed while it runs | `done`, `total`, `step`, `steps` |
| `NEEDS_INPUT` | It ended asking you something | `question` |
| `PAUSED`, `RESUMED` | Set aside; queued again (resumed or answered) | |
| `DONE`, `FAILED`, `CANCELLED`, `INTERRUPTED` | It ended | `result` (the first 500 characters) |

Every event has `eventId` (unique), `seq` (increasing, the order they happened in), `type`,
`taskId`, `account`, `owner`, `state` (after it), `progress`, `at`, `title`, `seconds` and
`costUsd`. Never a token or a prompt.

Where they go:

- **The live stream.** `GET /api/activity/events` on the control plane (`?all=true` for everyone's)
  is a stream of server-sent events, named by type, with the event as JSON in `data` and its
  `seq` as `id`. It is the console's token that opens it (the `Authorization` header, or the
  console's cookie, which is what a browser's `EventSource` sends), and `baton-claude-code` decides
  with that token what it carries, by the same rule as the page: your own accounts' tasks;
  everyone's only with `baton-activity-admin` (403 otherwise). `baton-claude-code` itself is never
  exposed: the control plane copies the stream through. A proxy in front must not buffer it: the
  compose Caddyfile has `flush_interval -1`; with nginx, `proxy_buffering off` (the control plane
  also sends `X-Accel-Buffering: no`).
- **The Activity page.** Mateu has no clean way for the server to push new field values into an
  open page, so the page still asks every five seconds, but only "anything new?": a number that
  moves when, and only when, something you see changed (`GET /activity/version`). It reads the
  tasks again when it moved, and once every thirty seconds anyway, for the clocks.
- **The account's webhook**, for the types in its `notifyEvents` (by default `DONE`, `NEEDS_INPUT`,
  `FAILED` and `CANCELLED`: what it was always told). The body is the same JSON as before, plus
  `type`. See [Claude Code accounts](/catalogues/claude-code-accounts/#background-tasks).
- **Kafka**, when it is on (below).

### Task events in Kafka

Off by default. Set `BATON_TASK_EVENTS_KAFKA_BOOTSTRAP` on `baton-claude-code` to your brokers
(`BATON_TASK_EVENTS_KAFKA_TOPIC` to change the topic, `baton.task-events` by default) and each event
is one record, keyed by the task's id (so one task's events stay in order in one partition), with
the event as JSON:

```json
{"eventId":"5f0c…","seq":42,"type":"NEEDS_INPUT","taskId":"a1b2c3d4","account":"ana-claude",
 "owner":"ana","state":"DONE","progress":"Needs you","at":"2026-12-07T10:15:02Z",
 "title":"Fix the failing build","done":2,"total":3,"step":"Check","steps":["Read the code",
 "Fix the test","Check"],"question":"Shall I also bump the version?","result":"Shall I also bump the version?",
 "costUsd":0.41,"seconds":184}
```

An [EventConductor](/guides/eventconductor/) flow (or anything else that reads Kafka) can react to
them: page someone on `NEEDS_INPUT`, open an issue on `FAILED`, post the result of a `DONE` to a
channel. With the compose stack and its EventConductor overlay, whose Redpanda speaks Kafka:

```bash
cd deploy/compose
BATON_TASK_EVENTS_KAFKA_BOOTSTRAP=redpanda:9092 docker compose -f compose.yaml \
  -f compose.eventconductor.yaml --profile claude-code up -d
docker compose -f compose.yaml -f compose.eventconductor.yaml exec redpanda \
  rpk topic consume baton.task-events --format '%k %v\n'
```

Sending is best effort: a record that cannot be sent is logged, and the task never waits for Kafka.

## Whose tasks you see

You see and control the tasks of the Claude Code accounts you own, whoever asked for them (an agent
of yours, a flow your account allows). `baton-claude-code` enforces it with your own token: the
console forwards it and never uses a service identity, so it cannot show more than you may see.

People with the role `baton-activity-admin` also get an **All agents** toggle: everyone's tasks,
grouped by owner and account. They may pause, resume and cancel any task, for support; each of
those is recorded in the task's history with their name and shown to its owner. Answering a task's
question stays the owner's, because an answer speaks for them in their own Claude Code, and so does
asking for a task.

The role is separate from `baton-admin`, which opens the console: editing catalogues is not the
same as reading what other people's Claude Code is doing. In the compose realm `dev` has it, so it
can be tried; give it to nobody else unless they do support.

## What it does not do yet

- Agents other than Claude Code tasks (chat turns, flows, workflow executions) are not shown here.
- The live stream does not replay what happened while you were not connected (`Last-Event-ID` is
  ignored): read `GET /activity` when you connect, then follow the stream.
- A paused task's partial run reports no usage: Claude Code reports usage when a run ends, and a
  stopped run does not end.
