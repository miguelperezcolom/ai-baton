# Baton Claude Code — a personal Claude Code, run remotely, governed by Baton

Status: implemented on branch `feat/claude-code-runner` (based on `feat/baton-flows`), phases 1–6,
each green (`mvn verify`) in its own commit. Pending: the end-to-end run with a real token, by the
account owner. Docs: `catalogues/claude-code-accounts` and the tutorial `tutorials/remote-claude-code`.

## Goal

Run Claude Code on a server with **a person's own Claude subscription** (Pro/Max, the same login
as the CLI, not an API key, so it uses that person's plan quota) and ask it for things from
anywhere: the console chat, A2A, a flow step. It should feel like asking your own machine. The
account is configured in Baton's console, and only its owner can use it.

## What already exists (and is reused)

| Need | Already there |
|---|---|
| Talking to an agent: chat with streaming, sessions, A2A, workflow steps | `baton-agent` |
| Who may reach which agent: routes, roles, guardrails | control plane + `baton-agent` |
| Encrypted, write-only secrets that only a service with the service token can read | `Credential` (LLMs) and `ApiCredential` (APIs as MCP), served under `/internal/**` |
| A service that reads its own catalogue from the control plane | `baton-api-mcp` (`CatalogueClient`) |
| Usage records and budgets | `/internal/usage`, budgets |

## Decisions

1. **A new service, `baton-claude-code`.** It is a Spring Boot service like the other three,
   whose image also holds Node, the `claude` CLI, `git` and `gh`. For each request it runs
   `claude -p --output-format stream-json --verbose` in the account's workspace and passes the
   events on as they come.
   - Authentication: the account's long-lived OAuth token, from `claude setup-token`. It is passed
     to the process only as `CLAUDE_CODE_OAUTH_TOKEN`, never written to disk, and never
     put into a prompt.
   - Rejected: the Claude API / Agent SDK with an API key, because it bills outside the plan, which
     is the point of the request. Rejected too: running it inside `baton-agent`, because a coding
     agent with a shell must not share a container with the runtime that holds every model's key.

2. **A new catalogue, "Claude Code accounts".** Each entry has these fields:
   - `id`, `name`
   - `owner`: the Baton user (OIDC `preferred_username`/`sub`) whose subscription it is, and the
     only one who may use it
   - the OAuth token: encrypted and write-only, with a "Replace credential" action like the APIs'
   - optional `githubToken`: encrypted, so it can clone and push
   - `repositories` to clone into the workspace on first use
   - `model`: `opus` / `sonnet` / default
   - `permissionMode`, `allowedTools` / `disallowedTools`
   - `maxTurns`, `timeoutMinutes`
   - optional `appendSystemPrompt`
   - `enabled`

   It is editable in the console and declarable through GitOps (`kind: claudecode`, with the
   secrets as `tokenEnv` and `githubTokenEnv`). The console page explains how to get the token:
   `claude setup-token` on your own machine, then paste the result.

3. **To the rest of Baton it is an agent.** `Agent` gets an `engine`, either `MODEL` (today's,
   the default) or `CLAUDE_CODE` with a `claudeCodeAccountId`. Model, MCP and RAG settings do not
   apply to such an agent; Claude Code brings its own tools.
   - Routes, guardrails, the console chat, A2A peers and flow `AGENT` steps work unchanged:
     `baton-agent` resolves the agent as today and, for `CLAUDE_CODE`, forwards the turn to
     `baton-claude-code` instead of calling a model.
   - So "ask it remotely" is the existing chat (and A2A for programs), with no second front door.

4. **Personal, enforced twice.**
   - The control plane resolves a `CLAUDE_CODE` agent only for the account's owner.
   - `baton-claude-code` verifies the caller's token itself (Baton's rule: every service checks)
     and refuses anyone who is not the owner, even with a valid token and the right route.
   - A2A from another agent carries the original caller's token, so the same check holds.
   - A flow step runs as the flow's service account, so it is refused unless the account opts in
     with `allowServiceCallers`, off by default.
   - That keeps it within a personal subscription's terms: one person's plan, used by that
     person. A team-shared account is deliberately not offered.

5. **Workspace and sessions, "like my machine".**
   - Each account gets a persistent volume (`/workspaces/{accountId}`) holding the cloned repos and
     a `HOME` (git config, `~/.claude` session history), so state survives restarts.
   - A Baton chat session maps to a Claude Code session (`--session-id` the first time, `--resume`
     after), so a conversation continues where it left off.
   - One turn at a time per session; a second one waits or is refused with 409.

6. **Streaming and records.**
   - stream-json events become the chat's events: text deltas, tool calls shown as progress
     ("Editing src/Foo.java", "Running mvn test") and the final result.
   - The turn's `usage` and cost, as Claude Code reports them, go to `/internal/usage` against
     the agent and the user. They are for visibility; plan quota is not money, so budgets only
     count tokens here.
   - A Cancel stops the process (SIGINT, then SIGTERM).

7. **Safety of a remote shell.**
   - The container runs as a non-root user with only its workspace volume writable.
   - It has no Baton service token in its environment beyond what it needs to read its catalogue,
     and Claude Code's environment is scrubbed down to `HOME`, `PATH`, the OAuth token and
     `GH_TOKEN`.
   - The default `permissionMode` is `acceptEdits`, plus an explicit `allowedTools` list (Read,
     Edit, Write, Glob, Grep and `Bash(git:*)`, `Bash(mvn:*)`, `Bash(npm:*)`, …).
     `bypassPermissions` is available but labelled as such in the form.
   - Every turn is logged (who, which account, prompt length, tools used, duration, exit status),
     never the token.

## Phases

| # | Phase | Contents |
|---|---|---|
| 1 | Catalogue | Aggregate, migration `V6__claude_code_accounts.sql`, encrypted secrets, console CRUD, GitOps kind, `/internal/claude-code-accounts` |
| 2 | Agent engine | `Agent.engine` + `claudeCodeAccountId` (migration, form, GitOps), resolution with the owner check |
| 3 | `baton-claude-code` service | Module, security (JWT + owner), process runner, stream-json → events, sessions, workspace bootstrap (clone), cancel, usage |
| 4 | Runtime forwarding | `baton-agent`: `CLAUDE_CODE` agents forward chat, A2A and workflow turns to the service |
| 5 | Deploy + docs | Dockerfile target with the CLI, compose service and volume, Keycloak, docs page "Claude Code accounts" + a tutorial, `mvn verify`, end-to-end with a real token (by the account owner) |
| 6 | Background tasks | `/task`, `/tasks`, `/cancel` in the chat: a per-account queue in `baton-claude-code` that runs whether or not anyone is connected, kept on the volume, recovered after a restart, with its own time limit, usage records and a notification (webhook, email) when each ends |

## Open points

- Whether to also offer the official **Remote Control** (driving a session from the Claude app)
  for the same account. It is complementary and outside Baton; not planned.
- Several accounts per owner (personal + work) are allowed by the design; the route picks which.
