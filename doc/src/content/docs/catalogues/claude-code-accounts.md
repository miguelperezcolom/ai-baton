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
| `model` | `opus`, `sonnet`, a full model id, or empty for Claude Code's default. |
| `permissionMode` | `ACCEPT_EDITS` (default), `DEFAULT`, `PLAN` (reads and plans, changes nothing) or `BYPASS_PERMISSIONS` (no checks at all: only for a workspace you're willing to lose). |
| `allowedTools` | Tools Claude Code may use without asking: `Read`, `Edit`, `Bash(git:*)`… The default covers reading, editing, git, gh, Maven and npm. |
| `disallowedTools` | Tools it may never use, e.g. `Bash(rm:*)`, `WebFetch`. |
| `maxTurns` | Optional cap on Claude Code's own agentic turns per request. |
| `timeoutMinutes` | How long one request may run before it is stopped. Default 30, at most 24 h. |
| `appendSystemPrompt` | Appended to Claude Code's system prompt, after the agent's own. |
| `allowServiceCallers` | Off by default. When on, a Baton service (a flow step, whose token is a `service-account-…`) may also use it. |
| `taskTimeoutMinutes` | How long one [background task](#background-tasks) may run. Default 240, at most 1440 (24 h). |
| `notifyEmail` | Optional. Emailed when a background task ends. Needs the service's mail settings (`BATON_SMTP_HOST`). |
| `notifyUrl` | Optional. A webhook POSTed to when a background task ends: a Slack incoming webhook, an ntfy topic, your own. |
| `remoteControl` | Off by default. When on, the owner may open [Remote Control](#remote-control) on the account's workspace. |
| `pluginMarketplaces` | [Plugin](#plugins-and-skills) marketplaces to add: `owner/repo` on GitHub (optionally `#ref`) or a git URL. |
| `plugins` | Plugins to install, as `name@marketplace`, with the marketplace's own name (`claude plugin marketplace list` shows it; `anthropics/claude-code` is `claude-code-plugins`). One taken off the list is uninstalled. |
| `skills` | Git repositories of [skills](#plugins-and-skills): every directory in them with a `SKILL.md` becomes a skill. |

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
`HOME`: git config and Claude Code's session history) and `/workspaces/{account}/work` (the cloned
repositories, Claude Code's working directory). It survives restarts.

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
| `/task <what to do>` | Queues the task and answers at once with its id. |
| `/tasks` | The latest tasks: state, progress, time, and what each running one is doing now. |
| `/tasks <id>` | One task, with Claude Code's answer, or its question, when it has ended. |
| `/pause <id>` | Stops a running task at its next safe point, keeping its conversation; a waiting one is set aside. |
| `/resume <id> [instruction]` | Puts a paused (or interrupted) task back in the queue, to carry on in the same conversation. |
| `/answer <id> <answer>` | Answers the question a task ended with; it carries on in the same conversation. |
| `/cancel <id>` | Cancels a waiting or paused task, or stops a running one. |

- An account's tasks run **one after another**, because they share its work tree. A chat turn can
  still run beside one.
- Each task is a Claude Code session of its own, in the same workspace and with the same settings
  as a chat turn, and with its own time limit (`taskTimeoutMinutes`).
- When a task ends, or ends needing you, the account's `notifyEmail` and `notifyUrl` are told. The
  webhook body is JSON with `text` (what Slack shows), `id`, `state`, `title`, `seconds`, `result`,
  `needsInput` and, when it asks, `question`, each up to 3,000 characters.
- A task reports its progress: it is given two tools of its own, `report_progress` and
  `needs_input`, and a paragraph of system prompt saying when to use them. See
  [Agent activity](/guides/agent-activity/).
- Tasks are kept on the account's volume (`/workspaces/{account}/tasks`). After a restart, waiting
  tasks run again and a task that was running is marked *interrupted*. Its session is kept:
  `/resume <id>` continues it.
- Usage is recorded when a task ends, against the agent it was asked through.
- Programs can use the same tasks over HTTP, through the agent runtime's chat endpoints (the
  commands above) or, inside the cluster, `baton-claude-code`'s `/accounts/{id}/tasks` (see
  [HTTP endpoints](/reference/http-api/)).
- The console's **Activity** page shows your tasks, with a progress bar each, and pauses, resumes,
  answers and cancels them.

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
