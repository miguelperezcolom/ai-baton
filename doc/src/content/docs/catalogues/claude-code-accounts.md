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

## Claude Code accounts page

Lists the accounts with their owner, model, permission mode and whether a token is set. The
form explains how to get the token. **Remove GitHub token** clears the GitHub token.

See [Your Claude Code, remotely](/tutorials/remote-claude-code/) for a walk-through.
