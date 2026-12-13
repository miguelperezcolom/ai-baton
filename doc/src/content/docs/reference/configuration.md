---
title: "Configuration"
description: "Every environment variable of every Baton service."
---

Every Baton setting is an environment variable, read by Spring Boot from each module's
`src/main/resources/application.yaml` (and `application-workflow.yaml` and
`application.properties`). The defaults suit a local run against the compose stack; compose
overrides several of them (see [Quickstart](/guides/quickstart/)). An empty default means "not set".

## Baton control plane: server and database

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8110` | HTTP port. |
| `BATON_DB_URL` | `jdbc:postgresql://localhost:5432/baton` | The control plane's PostgreSQL. It holds the catalogues and the only copy of the encrypted credentials. |
| `BATON_DB_USERNAME` | `baton` | |
| `BATON_DB_PASSWORD` | `baton` | |
| `BATON_DB_POOL_SIZE` | `8` | Maximum connection pool size. |
| `BATON_DDL_AUTO` | `validate` | Hibernate `ddl-auto`. The schema is created by Flyway. |
| `BATON_CRYPTO_KEY` | | 32 bytes, base64. Encrypts model keys, API secrets and RAG connection URLs (AES-256-GCM). Unset: credentials cannot be stored or read and the seed does not run. Changing it makes stored credentials unreadable. |
| `BATON_TRACING_SAMPLING` | `0.0` | Trace sampling probability. |
| `OTLP_TRACING_ENDPOINT` | `http://localhost:4318/v1/traces` | OTLP endpoint for traces. |

Actuator exposes `health`, `info` and `prometheus` under `/actuator`.

## Baton control plane: security

| Variable | Default | Meaning |
|---|---|---|
| `BATON_OIDC_ISSUER` | `http://localhost:8180/realms/baton` | Expected `iss` of tokens, and the issuer the console signs in with. |
| `BATON_OIDC_JWKS_URI` | `http://localhost:8180/realms/baton/protocol/openid-connect/certs` | Where the signing keys are fetched from. |
| `BATON_OIDC_CLIENT_ID` | `baton-console` | The public OIDC client the console signs in with (`application.properties`). |
| `BATON_OIDC_ROLES_CLAIM` | `realm_access.roles` | Claim path of the roles. |
| `BATON_OIDC_TENANT_CLAIM` | `tenant` | Declared for symmetry with the other services; the control plane reads the tenant from what the agent runtime sends. |
| `BATON_ADMIN_ROLE` | `baton-admin` | Role every console call requires. |
| `BATON_SERVICE_TOKEN` | | Shared secret required on `/internal/**` (header `X-Baton-Service-Token`). Unset: `/internal/**` refuses everything. |

## Baton control plane: agents

| Variable | Default | Meaning |
|---|---|---|
| `BATON_AGENT_URL` | `http://localhost:8095` | Agent runtime base URL. Peer and guardrail A2A URLs are this plus `/a2a/{agentId}`. |
| `BATON_CLAUDE_CODE_URL` | `http://localhost:8120` | `baton-claude-code` base URL. A Claude Code agent is served this plus `/accounts/{account}`. |
| `BATON_DEFAULT_AGENT_ID` | `assistant` | The agent that answers when no route matches and the request names no default. Also the id of the seeded agent. |
| `BATON_USAGE_RETENTION_DAYS` | `90` | Days of token usage kept. Never less than 32. |
| `BATON_USAGE_PURGE_CRON` | `0 30 3 * * *` | When old usage rows are deleted (Spring cron, with seconds). |

## Baton control plane: first-start seed

Applies only when the LLM, MCP, RAG and agent catalogues are all empty.

| Variable | Default | Meaning |
|---|---|---|
| `BATON_SEED_ENABLED` | `true` | Seed a first assistant. |
| `BATON_SEED_LLM_PROVIDER` | `ANTHROPIC` | `ANTHROPIC`, `OPENAI` or `OPENAI_COMPATIBLE`. |
| `BATON_SEED_LLM_MODEL` | `claude-sonnet-5-5` | Model id. |
| `BATON_SEED_LLM_BASE_URL` | | Required for `OPENAI_COMPATIBLE`. |
| `BATON_SEED_LLM_API_KEY` | | May be empty: set it later in the console. |
| `BATON_SEED_EMBEDDINGS_MODEL` | `intfloat/multilingual-e5-small` | Embedding model id. |
| `BATON_SEED_EMBEDDINGS_URL` | | OpenAI-shaped embeddings server. Empty: no embedding model and no RAG source are seeded. |
| `BATON_SEED_EMBEDDINGS_API_KEY` | `local` | |
| `BATON_SEED_RAG_URL` | | JDBC URL of the pgvector database for the documentation source. Empty: no RAG source is seeded. |
| `BATON_SEED_MCP_SERVERS` | | MCP servers for the assistant, `id=url` pairs separated by commas. |

## Baton control plane: GitOps

| Variable | Default | Meaning |
|---|---|---|
| `BATON_GITOPS_ENABLED` | `false` | Reconcile the catalogues from YAML. |
| `BATON_GITOPS_SOURCE` | `github` | `github` or `directory`. |
| `BATON_GITOPS_DIRECTORY` | | Directory for the `directory` source. Required with it. |
| `BATON_GITOPS_REPO` | | GitHub repository, `owner/name`. |
| `BATON_GITOPS_BRANCH` | `main` | |
| `BATON_GITOPS_PATH` | `baton` | Directory in the repository that holds the YAML. |
| `BATON_GITOPS_GITHUB_TOKEN` | | GitHub token with read access (private repositories). |
| `BATON_GITHUB_AUTOPILOT_SECRET` | | HMAC secret of the [GitHub autopilot](/guides/github-autopilot/)'s webhooks. Required for `POST /webhooks/github/autopilot/{account}` to accept an event. |
| `BATON_GITOPS_WEBHOOK_SECRET` | | HMAC secret of the GitHub webhook. Required for `POST /webhooks/github` to accept a push. |
| `BATON_GITOPS_SYNC_ON_STARTUP` | `true` | Sync once the control plane is ready. |
| `BATON_GITOPS_POLL_ENABLED` | `false` | Sync on a timer. |
| `BATON_GITOPS_POLL_MS` | `300000` | Poll interval in milliseconds. |
| `BATON_GITOPS_API_BASE` | `https://api.github.com` | GitHub API base URL. |

Variables named by `credentialEnv` or `connectionEnv` in the YAML are read from the control
plane's environment too.

## Baton control plane: EventConductor

| Variable | Default | Meaning |
|---|---|---|
| `BATON_WORKFLOW_WORKER_URL` | `http://localhost:8096` | The workflow worker. Used for the console's Workflow agent executions page and as the base of workflow peers' A2A URLs. |
| `BATON_WORKFLOW_AUDIENCE` | `workflow-agent-executor` | Audience required in tokens on `/internal/workflow-agents` and `/internal/workflow-agent-executions/**`. |
| `BATON_WORKFLOW_CLIENT_ID` | `workflow-agent-executor` | Required `azp` of those tokens. |

Those tokens are also checked against `BATON_OIDC_ISSUER` and `BATON_OIDC_JWKS_URI`.

## Baton agent runtime

`baton-agent`, `src/main/resources/application.yaml`.

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8095` | HTTP port. |
| `BATON_CONTROL_PLANE_URL` | `http://localhost:8110` | Where agent configurations, RAG searches and usage reports go. Use the internal address, not the public proxy. |
| `BATON_SERVICE_TOKEN` | | Sent on `/internal/**` calls. Same value as on the control plane. |
| `BATON_OIDC_ISSUER` | `http://localhost:8180/realms/baton` | Expected `iss` of callers' tokens. |
| `BATON_OIDC_JWKS_URI` | `http://localhost:8180/realms/baton/protocol/openid-connect/certs` | Signing keys. Unset: every chat and A2A request is refused. |
| `BATON_OIDC_AUDIENCE` | | Required audience, when set. |
| `BATON_OIDC_ROLES_CLAIM` | `realm_access.roles` | Claim path of the roles. |
| `BATON_OIDC_TENANT_CLAIM` | `tenant` | Claim path of the tenant, for routes and budgets. |
| `BATON_USER_ROLE` | | Role needed to chat or call A2A. Empty: any valid token. |
| `BATON_AGENT_URL` | `http://localhost:8095` | This service's address as announced in Agent Cards. Should match the control plane's `BATON_AGENT_URL`. |
| `BATON_A2A_MAX_DEPTH` | `2` | Maximum A2A hops after a person's prompt. |
| `BATON_A2A_TIMEOUT_SECONDS` | `120` | Timeout of one A2A call, including the other agent's turn. |
| `BATON_LLM_TIMEOUT` | `PT5M` | How long one model call may take, the first token included (ISO-8601 duration). Applies to OpenAI and OpenAI-compatible models, in chat and in the workflow worker. |
| `BATON_AGENT_DB_URL` | | JDBC URL of the PostgreSQL database for saved conversations and agent state. Empty: they are kept in memory (lost on a restart, not shared between replicas). See [Conversations and state](/guides/conversations-and-state/). |
| `BATON_AGENT_DB_USERNAME` | | Its user. |
| `BATON_AGENT_DB_PASSWORD` | | Its password. |
| `BATON_AGENT_DB_SCHEMA` | | Schema to create and migrate (Flyway, on start). Compose uses `baton_agent`. Empty: the user's default schema. |
| `BATON_AGENT_DB_POOL_SIZE` | `10` | Connection pool size. |
| `BATON_CONVERSATION_HISTORY_MESSAGES` | `20` | How many of a conversation's last messages the model is shown, for agents that do not set `historyMessages`. |
| `BATON_CONVERSATION_RETENTION_DAYS` | `180` | A conversation is deleted this many days after its last message. |
| `BATON_CAPTURE_CONTENT` | `none` | What traces keep of conversations: `none`, `redacted` or `full`. |
| `BATON_CAPTURE_MAX_CHARS` | `16384` | Maximum length of a captured value. |
| `BATON_TRACING_SAMPLING` | `0.0` | Trace sampling probability. |
| `OTLP_TRACING_ENDPOINT` | `http://localhost:4318/v1/traces` | OTLP endpoint for traces. |

`baton.a2a.require-token` is fixed to `true` in the file: A2A messages need a bearer token.
Readiness (`/actuator/health/readiness`) stays down until the runtime has reached the control plane.

## Baton workflow worker

`baton-agent` with `SPRING_PROFILES_ACTIVE=workflow` adds
`src/main/resources/application-workflow.yaml`. `BATON_CONTROL_PLANE_URL`, `BATON_OIDC_ISSUER` and
`BATON_OIDC_JWKS_URI` from the table above apply too.

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8096` | HTTP port. |
| `BATON_WORKFLOW_DB_URL` | `jdbc:postgresql://localhost:5432/baton_workflow` | The worker's own PostgreSQL database. |
| `BATON_WORKFLOW_DB_USERNAME` | `baton` | |
| `BATON_WORKFLOW_DB_PASSWORD` | `baton` | |
| `BATON_KAFKA_BROKERS` | `localhost:9092` | Kafka bootstrap servers. |
| `BATON_WORKFLOW_TOPIC` | `agent-calls` | Topic the `run-agent@1` tasks arrive on. |
| `BATON_WORKFLOW_GROUP` | `baton-workflow-worker` | Kafka consumer group. |
| `BATON_WORKFLOW_REPLIES_TOPIC` | `upstream` | Topic the replies go to (EventConductor's upstream topic). |
| `BATON_WORKFLOW_TOKEN_URI` | `http://localhost:8180/realms/baton/protocol/openid-connect/token` | Token endpoint for the worker's client-credentials token. |
| `BATON_WORKFLOW_CLIENT_ID` | `workflow-agent-executor` | The worker's OIDC client. |
| `BATON_WORKFLOW_CLIENT_SECRET` | | Its secret. |
| `BATON_WORKFLOW_AUDIENCE` | `workflow-agent-executor` | Audience required on the worker's A2A endpoint. |
| `BATON_WORKFLOW_MAX_ROUNDS` | `20` | Maximum model rounds per invocation. |
| `BATON_WORKFLOW_MAX_TOOL_CALLS` | `50` | Maximum tool calls per invocation chain. |

## Baton API MCP server

`baton-api-mcp`, `src/main/resources/application.yaml`.

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8113` | HTTP port. |
| `BATON_CONTROL_PLANE_URL` | `http://localhost:8110` | Where the "APIs as MCP" catalogue is read from. Use the internal address. |
| `BATON_API_MCP_REFRESH_INTERVAL` | `30s` | How often the catalogue is read again. Only changed entries are remounted. |
| `BATON_API_MCP_INITIAL_DELAY` | `2s` | Delay before the first read. |
| `BATON_SERVICE_TOKEN` | | Sent on `/internal/**` calls. |
| `BATON_OIDC_ISSUER` | | Expected `iss` of callers' tokens, for role-restricted tools. |
| `BATON_OIDC_JWKS_URI` | | Signing keys. Unset: tools with `requiredRoles` are not served. |
| `BATON_OIDC_AUDIENCE` | | Required audience, when set. |
| `BATON_OIDC_ROLES_CLAIM` | `realm_access.roles` | Claim path of the roles. |
| `BATON_OIDC_TENANT_CLAIM` | `tenant` | Claim path of the tenant. |

## Baton Claude Code runner

`baton-claude-code`, `src/main/resources/application.yaml`.

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8120` | HTTP port. |
| `BATON_CONTROL_PLANE_URL` | `http://localhost:8110` | Where the accounts are read from. Use the internal address. |
| `BATON_CLAUDE_CODE_ACCOUNTS_TTL` | `30s` | How long an account read is reused: how late a replaced token or a disabled account takes effect. |
| `BATON_CLAUDE_CODE_BINARY` | `claude` | The CLI. |
| `BATON_CLAUDE_CODE_WORKSPACES` | `/workspaces` | One directory per account: its `HOME` and its work tree. Keep it on a volume. |
| `BATON_CLAUDE_CODE_MAX_TURNS_PER_ACCOUNT` | `2` | Requests that may run at once for one account. |
| `BATON_CLAUDE_CODE_MAX_TURNS` | `8` | Requests that may run at once in total. |
| `BATON_SERVICE_ACCOUNT_PREFIX` | `service-account-` | How a service's token (a flow) is told from a person's. |
| `BATON_CLAUDE_CODE_MAX_QUEUED_TASKS` | `20` | Background tasks an account may have waiting. |
| `BATON_CLAUDE_CODE_TASK_RETRY` | `15s` | How long a task waits before trying again when its account is at its turn limit. |
| `BATON_CLAUDE_CODE_TASK_PAUSE_WAIT` | `2m` | A task asked to pause stops at its next safe point (no tool at work), or after this at the latest. |
| `BATON_CLAUDE_CODE_TRANSCRIPT_RETENTION_DAYS` | `90` | Days a task's [transcript](/guides/agent-activity/#conversation) is kept after its last entry; checked at startup and daily. A removed task's goes with it. |
| `BATON_ACTIVITY_ADMIN_ROLE` | `baton-activity-admin` | The role that sees everyone's tasks in [Agent activity](/guides/agent-activity/) and may pause, resume or cancel them. |
| `BATON_CLAUDE_CODE_TASK_TOOLS_URL` | `http://127.0.0.1:${SERVER_PORT}` | Where a task's Claude Code reaches this service's MCP server for its progress tools. The CLI runs in the same container, so the default fits. |
| `BATON_SMTP_HOST`, `BATON_SMTP_PORT` (`587`), `BATON_SMTP_USERNAME`, `BATON_SMTP_PASSWORD` | | Mail server for the accounts' `notifyEmail`. Unset: no email. `BATON_SMTP_AUTH` and `BATON_SMTP_STARTTLS` default to `true`. |
| `BATON_MAIL_FROM` | `baton@localhost` | Sender of those emails. |
| `BATON_TASK_EVENTS_KAFKA_BOOTSTRAP` | | Kafka brokers to publish [task events](/guides/agent-activity/#task-events-in-kafka) to. Unset: none are sent to Kafka. |
| `BATON_TASK_EVENTS_KAFKA_TOPIC` | `baton.task-events` | Their topic. Records are keyed by task id. |
| `BATON_SERVICE_TOKEN` | | Sent on `/internal/**` calls. |
| `BATON_OIDC_ISSUER`, `BATON_OIDC_JWKS_URI`, `BATON_OIDC_AUDIENCE` | | As for the agent runtime. Without the JWKS URI every request is refused (503). |

## Baton compose variables

Read by `deploy/compose/compose.yaml` and `compose.eventconductor.yaml` from `.env`:

| Variable | Default in compose | Meaning |
|---|---|---|
| `BATON_CRYPTO_KEY` | required | Passed to the control plane. |
| `BATON_SERVICE_TOKEN` | required | Passed to every Baton service. |
| `BATON_DB_PASSWORD` | `baton` | PostgreSQL password, for every service. |
| `KEYCLOAK_ADMIN_PASSWORD` | `admin` | Keycloak bootstrap admin password. |
| `BATON_OLLAMA_CHAT_MODEL` | `qwen2.5:3b` | Chat model pulled into Ollama. |
| `BATON_OLLAMA_EMBEDDING_MODEL` | `nomic-embed-text` | Embedding model pulled and seeded. |
| `BATON_SEED_LLM_PROVIDER` | `OPENAI_COMPATIBLE` | Seeded model provider. |
| `BATON_SEED_LLM_MODEL` | `qwen2.5:3b` | Seeded model. |
| `BATON_SEED_LLM_BASE_URL` | `http://ollama:11434` when unset | Set it empty for Anthropic or OpenAI. |
| `BATON_SEED_LLM_API_KEY` | `ollama` when unset or empty | Seeded model key. |
| `BATON_SEED_MCP_SERVERS` | empty | Seeded MCP servers. |
| `BATON_VERSION` | `local` | Tag of the Baton images. |
| `BATON_WORKFLOW_CLIENT_SECRET` | `dev-workflow-agent-executor-secret` | Secret of the `workflow-agent-executor` client, for the engine and the worker. |
| `EVENTCONDUCTOR_VERSION` | `2.42.1` | EventConductor engine image tag. |
