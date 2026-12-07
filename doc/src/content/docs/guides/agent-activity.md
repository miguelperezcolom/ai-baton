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
**Resume**, **Answer**, **Cancel** and **Remove**. The page reads again every five seconds by itself.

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

## Remove

**Remove** (or `/remove <id>`) deletes a task that has ended (done, failed, cancelled or
interrupted), and its work tree; cancel a running or paused one first. What it left uncommitted is
committed to its branch, and the branch is kept while it holds commits found on no other branch:
the message says which. It is the owner's alone.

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
- A paused task's partial run reports no usage: Claude Code reports usage when a run ends, and a
  stopped run does not end.
