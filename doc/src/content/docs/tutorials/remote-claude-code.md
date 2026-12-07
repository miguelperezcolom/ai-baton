---
title: "Your Claude Code, remotely"
description: "Run Claude Code on a server with your own Claude subscription, and ask it things from Baton's chat."
---

This tutorial sets up a Claude Code that runs on the Baton server with **your own Claude
subscription** and your repositories. You can then ask it for things from the chat panel, or
from any program over A2A, as you would on your own machine. It uses the
[Quickstart](/guides/quickstart/) stack.

You need:

- a Claude Pro or Max subscription;
- the `claude` CLI on your own machine, to get a token;
- a GitHub token if the repositories are private or you want it to push.

## 1. Start baton-claude-code

It is an opt-in service in compose, because its image carries the CLI, git, gh, Node, a JDK and
Maven:

```bash
cd deploy/compose
docker compose --profile claude-code up -d --build
```

It listens on port 8120, inside the compose network only: just the agent runtime calls it.

## 2. Get your token

On your own machine:

```bash
claude setup-token
```

Sign in with your Claude account and copy the token it prints.

## 3. Create the account

Sign in to the console as yourself (in compose, `dev` / `dev`). Open **Claude Code accounts →
New** and fill in:

- **Id** `my-claude`, **Name** "My Claude Code";
- **Owner** `dev`: your username. Only you can use it;
- **Token**: the one from step 2;
- **GitHub token** (optional), and **Repositories**, one per line, e.g.
  `https://github.com/you/your-repo.git`.

Leave the permission mode as `ACCEPT_EDITS` and the allowed tools as they are.

## 4. Create the agent

**Agents → New**: id `my-code`, name "My Claude Code", and, instead of a model, **Claude Code
account** `my-claude`. The system prompt can be short: "You work on my repositories. Answer in
Spanish." "Preview resolved configuration" shows it runs on Claude Code.

## 5. Route yourself to it

So that the chat sends you to it: **Routes → New**, target `my-code`. Match it to a role only you
have, or to a channel (a console of your own, `X-Agent-Channel`). A route that sends someone else
there gets them a refusal, never your subscription.

## 6. Ask it

In the chat panel: "Run the tests of your-repo and tell me what fails". The panel shows what
Claude Code does ("Running mvn test", "Editing src/…") and then its answer. The next message
continues the same session.

## 7. Leave it working

For something long, make it a task: it keeps going after you close the chat, or your laptop.

```text
/task Update every dependency of your-repo to its latest version, fix what breaks, and open a pull request
```

The answer is the task's id and its branch, `baton/task-<id>`: each task works in a git worktree
of its own, starting from the default branch as GitHub has it now, so two or three can run at once
(the account's **Max concurrent tasks**, 2 by default) and your chat never sees their half-done
changes. A task can also say which model and how much effort it wants:

```text
/task --model sonnet --effort low Fix the typos in the README of your-repo
```

Later, from anywhere, `/tasks` shows how far along it is (a bar, once
Claude Code has told it its plan) and what it is doing, and `/tasks <id>` shows its answer once it
has finished. The console's **Activity** page shows the same, refreshing itself: open it to watch.

To be told when it ends, set the account's **Notify webhook**. For example,
`https://ntfy.sh/<a-topic-of-yours>` sends a push to the ntfy app on your phone. Alternatively,
set **Notify email** if the service has mail settings.

Need to stop it for a while? `/pause <id>` stops it at its next
safe point, keeping its conversation, and `/resume <id>` carries it on where it left off; add an
instruction to steer it: `/resume <id> skip the Spring Boot upgrade`. When a task cannot go on
without you, it ends with a question, marked **needs you** (and notified): `/answer <id> yes, go
ahead` continues it. When you are done with it, `/remove <id>` frees its work tree; its branch is
kept if it holds work that is nowhere else. The [Agent activity](/guides/agent-activity/) guide has
the details.

## 8. Watch it from your phone

Turn on **Remote Control** in the account (the *Remote Control, plugins and skills* section) and
save. Then, in the chat:

```text
/login
```

Open the address it answers, sign in with your Claude account, and send the code claude.ai shows:
`/login <code>`. Then:

```text
/remote on
```

The answer is the session's address. It is also in [claude.ai/code](https://claude.ai/code) and
in the Claude app's Code tab, under the account's name, on your phone and your laptop. From there
you see what it does and can start or steer sessions in the workspace. `/remote off` stops it, and
`/logout` also signs out.

To give it your team's plugins and skills, list them in the same section: for example the
marketplace `anthropics/claude-code` (Anthropic's, named `claude-code-plugins`) with the plugin `code-review@claude-code-plugins`, and a git
repository of skills. They are installed before the next request; `/extensions` installs them now.

## From a program

With your own token:

```bash
curl -N http://localhost:8480/ai/api/agent/stream \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'X-Default-Agent: my-code' \
  -d '{"message":"What changed on main since yesterday?","sessionId":"phone-1"}'
```

## The same as YAML

Two files in the [GitOps](/guides/gitops/) repository, `my-claude.yaml`:

```yaml
kind: claudecode
id: my-claude
name: My Claude Code
owner: dev
tokenEnv: MY_CLAUDE_CODE_TOKEN     # read from the control plane's environment
githubTokenEnv: MY_GITHUB_TOKEN
repositories:
  - https://github.com/you/your-repo.git
model: opus
permissionMode: ACCEPT_EDITS
timeoutMinutes: 60
remoteControl: true
plugins: [code-review@claude-code-plugins]
pluginMarketplaces: [anthropics/claude-code]
```

and `my-code.yaml`:

```yaml
kind: agent
id: my-code
name: My Claude Code
claudeCode: my-claude
systemPrompt: You work on my repositories.
```

## Next

- [Claude Code accounts](/catalogues/claude-code-accounts/): every field, and how the workspace
  and sessions work.
- [Security](/guides/security/#baton-claude-code-authorization): who may call it.
