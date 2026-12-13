---
title: "Claude Code accounts"
description: "A person's own Claude subscription, run as Claude Code on a server, and the agents that use it."
---

A Claude Code account is **one person's own Claude subscription** (Pro or Max): the login the
`claude` CLI uses, not an API key. An agent that runs on one doesn't call a model. It runs Claude
Code in a workspace on the server, with that person's repositories, and answers through the usual
chat and A2A. So you can ask it for things from anywhere, as if it were your own machine, and it
uses your plan's quota instead of API billing.

Only the account's **owner** can use it. Baton enforces that twice: the control plane refuses to
resolve the agent for anyone else, and `baton-claude-code` checks the caller's token against the
owner again before it starts anything. Accounts can't be shared within a team; that's deliberate,
to keep within a personal subscription's terms.

## Claude Code account fields

| Field (YAML) | Meaning |
|---|---|
| `owner` | Required. The Baton user whose subscription it is: their `preferred_username` (or `sub`). Only they can use it. |
| Token (`tokenEnv`) | The long-lived OAuth token that `claude setup-token` prints. Encrypted, write-only, and passed to Claude Code only as `CLAUDE_CODE_OAUTH_TOKEN`. An account without one can't run. |
| GitHub token (`githubTokenEnv`) | Optional. Encrypted. Lets Claude Code clone private repositories, push, and use `gh`. |
| `repositories` | Git URLs to clone into the workspace the first time it is used. |
| `model` | `opus`, `sonnet`, `haiku`, `fable`, a full model id, or empty for Claude Code's default. A task may ask for another. |
| `effort` | `low`, `medium`, `high`, `xhigh` or `max` (Claude Code's `--effort`), or empty for its default. A task may ask for another. |
| `permissionMode` | `ACCEPT_EDITS` (default), `DEFAULT`, `PLAN` (reads and plans, changes nothing) or `BYPASS_PERMISSIONS` (no checks at all: only for a workspace you're willing to lose). |
| `allowedTools` | Tools Claude Code may use without asking: `Read`, `Edit`, `Bash(git:*)`… The default covers reading, editing, git, gh, Maven and npm. |
| `disallowedTools` | Tools it may never use, e.g. `Bash(rm:*)`, `WebFetch`. |
| `maxTurns` | Optional cap on Claude Code's own agentic turns per request. |
| `timeoutMinutes` | How long one request may run before it is stopped. Default 30, at most 24 h. |
| `appendSystemPrompt` | Appended to Claude Code's system prompt, after the agent's own. |
| `allowServiceCallers` | Off by default. When on, a Baton service (a flow step, whose token is a `service-account-…`) may also use it. |
| `taskTimeoutMinutes` | How long one [background task](#background-tasks) may run. Default 240, at most 1440 (24 h). |
| `maxConcurrentTasks` | How many background tasks run at once, each in a [work tree of its own](#parallel-tasks). Default 2, from 1 to 10. |
| `notifyEmail` | Optional. Emailed when a background task ends. Needs the service's mail settings (`BATON_SMTP_HOST`). |
| `notifyUrl` | Optional. A webhook POSTed to when a background task ends: a Slack incoming webhook, an ntfy topic, your own. |
| `notifyEvents` | Optional. The [task events](/guides/agent-activity/#live-activity) the webhook is told: `QUEUED`, `STARTED`, `PROGRESS`, `NEEDS_INPUT`, `PAUSED`, `RESUMED`, `DONE`, `FAILED`, `CANCELLED`, `INTERRUPTED`. Empty: `DONE`, `NEEDS_INPUT`, `FAILED` and `CANCELLED`, as before. |
| `remoteControl` | Off by default. When on, the owner may open [Remote Control](#remote-control) on the account's workspace. |
| `pluginMarketplaces` | [Plugin](#plugins-and-skills) marketplaces to add: `owner/repo` on GitHub (optionally `#ref`) or a git URL. |
| `plugins` | Plugins to install, as `name@marketplace`, with the marketplace's own name (`claude plugin marketplace list` shows it; `anthropics/claude-code` is `claude-code-plugins`). One taken off the list is uninstalled. |
| `skills` | Git repositories of [skills](#plugins-and-skills): every directory in them with a `SKILL.md` becomes a skill. |
| `github` | The [GitHub autopilot](/guides/github-autopilot/): `repositories` (`owner/repo`) it looks after, `authors` (GitHub logins) whose acts it follows, `triageLabel`, `fixLabel`, `specsPath`, and the model and effort of each phase: `triageModel`/`triageEffort` (default `haiku`/`low`), `planModel`/`planEffort` (`opus`/`high`; `planModel: none` skips planning) and `fixModel`/`fixEffort`, the implementation (`sonnet`/`medium`). `approvePlan` has the implementation wait for an author's `ok` on the plan. Off without repositories. |

## Get the token

On your own machine, with the Claude Code CLI installed:

```bash
claude setup-token
```

It opens the Claude sign-in and prints a token valid for a year. Paste it in the account's
**Token** field. The token is never shown again; to change it, paste a new one, and leave the
field empty to keep the stored one.

## Agents that run on Claude Code

In the [Agents](/catalogues/agents/) catalogue, an agent has either a **model** or a **Claude Code
account** (`claudeCode` in YAML). With an account:

- Its MCP servers, RAG sources and peers are ignored, with a warning: Claude Code brings its own
  tools (files, shell, git, the web).
- Its system prompt is appended to Claude Code's.
- Routes, input and output guardrails, budgets and usage records work as for any agent. Usage
  is the tokens Claude Code reports, cached input included. On a subscription that isn't money,
  so budgets only count tokens.
- It isn't published to EventConductor workflows.

## The workspace

Each account has a directory on the `baton-claude-code` volume: `/workspaces/{account}/home` (its
`HOME`: git config and Claude Code's session history), `/workspaces/{account}/work` (the cloned
repositories, where chat turns run) and `/workspaces/{account}/worktrees/{task}` (one per
[background task](#parallel-tasks)). It survives restarts.

A chat conversation is one Claude Code session: the first message starts it and the next ones
resume it, so it remembers what it did. A conversation runs one request at a time; a second one
while the first runs is refused (409). Closing the chat panel stops the request and kills Claude
Code.

Claude Code's environment holds only `HOME`, `PATH`, the OAuth token and `GH_TOKEN`: never the
Baton service token, nor any other secret of the service. Every request is logged with who, which
account, how long the prompt was, which tools it used, how long it took and how it ended. The
prompt itself and the token are never logged.

## Background tasks

A chat turn lasts as long as the chat waits for it: close the panel and Claude Code stops. For the
long jobs, give it a **task** instead. A task runs on the server whether or not anyone is still
connected, as on a machine of your own that you left working.

In the chat with a Claude Code agent:

| Message | What it does |
|---|---|
| `/task [--model <model>] [--effort <level>] <what to do>` | Queues the task and answers at once with its id and its branch. |
| `/tasks` | The latest tasks: state, progress, time, and what each running one is doing now. |
| `/tasks <id>` | One task, with Claude Code's answer, or its question, when it has ended. |
| `/pause <id>` | Stops a running task at its next safe point, keeping its conversation; a waiting one is set aside. |
| `/resume <id> [instruction]` | Puts a paused (or interrupted) task back in the queue, to carry on in the same conversation. |
| `/answer <id> <answer>` | Answers the question a task ended with; it carries on in the same conversation. |
| `/cancel <id>` | Cancels a waiting or paused task, or stops a running one. |
| `/remove <id>` | Removes a task that has ended, and its work tree. |

- Up to `maxConcurrentTasks` of an account's tasks run **at once**, each in a work tree of its own
  (see below); the rest wait, first queued, first started. Chat turns run beside them in the
  account's own work tree.
- Each task is a Claude Code session of its own, with the account's settings and its own time
  limit (`taskTimeoutMinutes`).
- `--model` (an alias such as `opus`, `sonnet`, `haiku`, `fable`, or a full model id) and
  `--effort` (`low`, `medium`, `high`, `xhigh`, `max`) choose them for that task; without them,
  the account's. Anything else is refused before the task is queued. Temperature is not a
  Claude Code setting, so there is none.
- When a task ends, or ends needing you, the account's `notifyEmail` and `notifyUrl` are told. The
  webhook body is JSON with `text` (what Slack shows), `type` (the event), `id`, `state`, `title`,
  `seconds`, `result`, `needsInput` and, when it asks, `question`, each up to 3,000 characters.
  With `notifyEvents` the webhook can be told other events too (`STARTED`, `PROGRESS`…, which also
  carry `done`, `total`, `step` and `steps`), or fewer; the email is always about a task ending.
- A task reports its progress: it is given two tools of its own, `report_progress` and
  `needs_input`, and a paragraph of system prompt saying when to use them. See
  [Agent activity](/guides/agent-activity/).
- Tasks are kept on the account's volume (`/workspaces/{account}/tasks`). After a restart, waiting
  tasks run again and a task that was running is marked *interrupted*. Its session and its work
  tree are kept: `/resume <id>` continues it, where it was.
- Usage is recorded when a task ends, against the agent it was asked through.
- Programs can use the same tasks over HTTP, through the agent runtime's chat endpoints (the
  commands above) or, inside the cluster, `baton-claude-code`'s `/accounts/{id}/tasks` (see
  [HTTP endpoints](/reference/http-api/)).
- The console's **Activity** page shows your tasks, with a progress bar each, their model,
  effort and branch, and pauses, resumes, answers, cancels and removes them.

### Parallel tasks

Each task gets its own directory, `/workspaces/{account}/worktrees/{task}`, with a
[git worktree](https://git-scm.com/docs/git-worktree) of every repository of the account, on a
branch of its own, `baton/task-{id}`. That is why several can run at once without stepping on
each other's files, and why a chat turn never sees a task's half-done changes.

- The branch starts at the repository's **default branch as the remote has it** when the task
  first runs (it is fetched first), not at whatever the work tree has checked out. A repository
  with no remote, or whose remote names no default branch, starts from the work tree's current
  commit; one with no commit at all is left out. The task's first message says so.
- Pausing, resuming, answering and an interruption by a restart keep the task in its own work
  tree and its own conversation: it goes on where it was.
- The task may commit and push its branch like any other; open a pull request from it, or merge
  it yourself.
- `/remove <id>` (or **Remove** on the Activity page) deletes a task that has ended, and its work
  tree. **Nothing it did is thrown away silently:** changes left uncommitted are committed to its
  branch first, and a branch holding commits found on no other branch (local or remote) is
  kept, and the answer says which. A branch whose work is already elsewhere (pushed, merged) is
  deleted. Files written outside the repositories, in the task's directory itself, go with it.
- Work trees are not removed on their own: a finished task keeps its own until you remove it.
- A task asked to continue an existing chat conversation (`conversation` over HTTP) runs in the
  account's work tree, where that conversation lives; so do tasks queued before this release.
- The account may run as many turns as `maxConcurrentTasks` plus one, for a chat beside its
  tasks, even above the service's `max-turns-per-account`. The service-wide `max-turns` still caps
  everything.

## Remote Control

With **Remote Control** on, the account's Claude Code also shows up in
[claude.ai/code](https://claude.ai/code) and in the Claude app's Code tab, on your phone or your
laptop, as a machine of your own would. From there you watch what it does and start or steer
sessions, in the account's workspace and with its settings (permission mode, plugins, skills).

It needs a claude.ai sign-in (Pro, Max, Team or Enterprise): the long-lived token the chat and the
tasks use is not enough. In the chat with a Claude Code agent of the account:

| Message | What it does |
|---|---|
| `/login` | Answers an address to sign in to claude.ai. Valid for 10 minutes. |
| `/login <code>` | Finishes the sign-in with the code claude.ai shows after it. |
| `/remote on` | Starts Remote Control and answers the session's address. |
| `/remote` | Whether it runs, and the address. |
| `/remote off` | Stops it. |
| `/logout` | Signs out of claude.ai and stops Remote Control. |

- Only the owner, with their own token: never a service, even when `allowServiceCallers` is on.
- The sign-in stays in the account's home (`/workspaces/{account}/home/.claude`) until `/logout`,
  as it would on your own machine. Anyone who can read that volume can use it: keep the volume
  as private as the tokens.
- The sign-in code is not kept in the chat's history nor written to traces; the chat shows
  `/login [code]` instead.
- When it stops on its own it is started again, with growing pauses; one that keeps failing at
  once is left off, and `/remote` shows its last lines. A restart of `baton-claude-code` brings
  it back. Turning `remoteControl` off in the console stops it within five minutes.
- The chat and the tasks keep using the long-lived token; the sign-in is only for Remote Control.

## Plugins and skills

The account's plugins and skills are installed in its home, the way you would install them on
your own machine, so the chat, the tasks and Remote Control all have them:

- `pluginMarketplaces` are added with `claude plugin marketplace add`, and `plugins` installed
  with `claude plugin install <name@marketplace> --scope user`. One taken off the list is
  uninstalled.
- Each `skills` repository is cloned under `~/.baton/skills/` (with the account's GitHub token, if
  private) and pulled again at most every 10 minutes. Every directory in it that holds a
  `SKILL.md` (up to three levels deep) is linked as `~/.claude/skills/<name>`. A skill of yours
  with the same name is never replaced. A repository taken off the list loses its links and its
  clone.
- They are applied before every turn and task, and only what changed runs. A step that fails is
  reported in the log and tried again next time; the turn still runs. `/extensions` in the chat
  applies them at once and lists what failed.
- Skills and plugins are code that Claude Code runs with the account's permissions: list only
  repositories and marketplaces you trust. The `allowedTools` and `disallowedTools` rules still
  apply (`Skill(name)` names one skill).

## Claude Code accounts page

Lists the accounts with their owner, model, permission mode and whether a token is set. The
form explains how to get the token. The **Remote Control, plugins and skills** section has the
`remoteControl` switch and the three lists, one entry per line. **Remove GitHub token** clears the GitHub token.

See [Your Claude Code, remotely](/tutorials/remote-claude-code/) for a walk-through.
