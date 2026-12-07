---
title: "Troubleshooting"
description: "Common problems running Baton, what causes them and how to fix them."
---

## Starting the stack

| Symptom | Cause and fix |
|---|---|
| `copy .env.example to .env` and compose stops | Run `cp .env.example .env` in `deploy/compose`. |
| A port is already in use | The stack publishes 8480 (console), 8180 (Keycloak), 8113 (api-mcp) and 11434 (Ollama). Stop what uses them, or change the published ports in `compose.yaml` and the redirect URIs in `keycloak/realm-baton.json`. |
| The first start takes very long | `ollama-pull` downloads about 2 GB of models once. Later starts reuse the `ollama` volume. |
| Sign-in loops back to Keycloak | The browser must use `localhost`, the issuer the tokens carry (`BATON_OIDC_ISSUER`). Opening the console at another host name breaks the token check. |
| 403 in the console | The user lacks `baton-admin`. In compose, sign in as `dev` / `dev`. |

## Chat

| Symptom | Cause and fix |
|---|---|
| The answer is a sentence about a model, budget or agent instead of an answer | The control plane refused the request (HTTP 409) and the runtime shows why: the agent's model is missing or has no key, a budget is spent, or the agent is disabled. Fix the entry it names. |
| Answers are slow or poor with the local model | `qwen2.5:3b` runs on the CPU and is small. Use a bigger model, or Claude or OpenAI. See [Quickstart](/guides/quickstart/#using-claude-instead-of-the-local-model). |
| The call fails after some minutes | One model call may take at most `BATON_LLM_TIMEOUT` (default `PT5M`). Raise it for slow local hardware. |
| "uses workload identity, and its token file … cannot be read" | The agent pod has no token at the path the model's entry names (default `/var/run/secrets/anthropic/token`). Mount a projected service account token there. See [Anthropic workload identity](/catalogues/models/#anthropic-workload-identity). |
| A model with workload identity answers 401 or 403 | Anthropic refused the token exchange: the token's issuer, subject or audience does not match the federation rule, or the rule covers more than one workspace and the entry names none. Check the rule on Anthropic's side and the entry's `workspaceId`. |
| The agent does not use a tool or source | Check **Preview resolved configuration** on the agent: disabled or unreachable entries are dropped with a warning. Then improve the tool's or source's description, which is what the model reads. |
| An MCP server's tools are missing | The runtime opens a new connection per prompt and skips a server that does not connect within 5 seconds. Use **Test connection** on the server's entry. |

## Claude Code

| Symptom | Cause and fix |
|---|---|
| "…'s own Claude Code: only they can use it" | You are not the account's `owner`. The owner is matched against the token's `preferred_username` or `sub`; check the spelling in the account. A route that sends other people to the agent gets them this refusal. |
| "…which this runtime cannot reach" or "Claude Code could not be reached" | `baton-claude-code` is not running, or the control plane's `BATON_CLAUDE_CODE_URL` is wrong. In compose, start it with `--profile claude-code`. |
| The answer says Claude Code ended without an answer, with "Invalid API key" or "/login" | The account's token is missing, expired or revoked. Run `claude setup-token` again in a terminal of your own and paste the new token. |
| Every turn is refused with 503 | `baton-claude-code` has no `BATON_OIDC_JWKS_URI`, so it cannot verify tokens and runs nothing. |
| "is still working on the previous message of this conversation" | One request per conversation at a time. Wait, or stop it. For long jobs, use `/task`. |
| A task stays queued | Up to the account's `maxConcurrentTasks` run at once (2 by default); `/tasks` shows which are running. When the service is at `BATON_CLAUDE_CODE_MAX_TURNS`, a task waits for a free slot. |
| `/remote on` says it needs a sign-in, or `/remote` shows *failed* | Remote Control needs a claude.ai sign-in (Pro, Max, Team or Enterprise), not the token: `/login`, open the address, then `/login <code>` with the whole code, `#` included. *Failed* shows its last lines; `/remote on` tries again. |
| A plugin or skill is missing | `/extensions` installs them now and lists what failed. A plugin is `name@marketplace` with the marketplace's own name (`anthropics/claude-code` is `claude-code-plugins`), and its marketplace must be listed too. A private skills repository needs the account's GitHub token. |
| A task is marked interrupted | `baton-claude-code` restarted while it ran. Its session is kept: `/resume <id>` (or **Resume** in Activity) continues it. |
| A task's bar never moves, or stays indeterminate | The task has not reported a plan. Claude Code is asked to call `report_progress`, but a short task may finish without it. If it never does, check that the CLI reaches `BATON_CLAUDE_CODE_TASK_TOOLS_URL` (the service's own port, from inside its container). |
| "Pausing at the next safe point…" for a long time | A tool is at work (a build, a test run) and the pause waits for it, at most `BATON_CLAUDE_CODE_TASK_PAUSE_WAIT` (2 min). Cancel stops it at once. |
| Pause or resume answers 409 | The task is not in a state for it: only a waiting or running task can be paused, only a paused or interrupted one resumed, and only one marked *needs you* answered. |
| Activity is empty though tasks run | It shows the tasks of the accounts you own, matched by the token's `preferred_username` or `sub` against the account's `owner`. Tasks asked through someone else's account are theirs. |
| **All agents** is missing, or answers 403 | It needs `baton-activity-admin`; `baton-admin` is not enough. In a realm imported before this role existed, add it in Keycloak and give it to whoever does support. |
| An administrator cannot answer a task | On purpose: an answer speaks for the owner in their own Claude Code. Pause, resume or cancel it, or ask the owner. |
| A private repository is not cloned | Set the account's GitHub token, and check the service's log: a clone that fails is reported in the first answer, not retried until the next turn. |

## APIs as MCP

| Symptom | Cause and fix |
|---|---|
| Import says it cannot fetch the document | The control plane, not your browser, fetches it. Check the URL from inside its network, or paste or upload the document instead. |
| Imported operations are not offered | Imported operations start unticked. Tick **Exposed** on each one you want, confirm the row, and save. |
| No endpoint at `/{id}/mcp` | The entry is disabled, nothing is ticked, the document cannot be read, or a REST entry has no base URL and its document declares no absolute server. The `baton-api-mcp` log says which. |
| A role-restricted tool is missing | `baton-api-mcp` mounts tools with required roles only when it can verify tokens (`BATON_OIDC_JWKS_URI`). |
| "This API needs a credential and none is stored" | Type the secret in **New secret** and save. |
| A SOAP WSDL is refused as rpc/encoded | That style is not supported. Most services offering it also offer a document/literal port, so check for one. |

## RAG

| Symptom | Cause and fix |
|---|---|
| "Ingest text" or searches fail | The embedding model must be reachable and have a credential, even one the server ignores (Ollama accepts any). |
| Searches return nothing useful | The collection was embedded with a different model than the source's `embeddingLlmId`. Re-ingest into a new collection. |
| Duplicated passages | Ingesting is not idempotent. Rebuild the source in a new collection. |
| The seeded documentation source is empty | The first-start ingest gave up while the embedding model was still downloading. Paste the documents with **Ingest text** on the source once the model is there. |

## GitOps

| Symptom | Cause and fix |
|---|---|
| A file is skipped | Each file needs `kind` and a valid entry. Errors are logged per file, and other files still apply. For `apimcp` and `rag`, the entry's own kind is `apiKind` and `store`, because `kind` names the catalogue. |
| A console edit was undone | The entry is owned by GitOps. Change it in the repository. |
| A secret did not change | `credentialEnv` names an environment variable of the control plane. If it is empty, the stored secret is kept and a warning is logged. |
