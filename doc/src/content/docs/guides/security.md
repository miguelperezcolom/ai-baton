---
title: "Security"
description: "Sign-in, roles, the service token, tool authorization and a production checklist."
---

Baton has no gateway that checks tokens on behalf of the services. Each service verifies what it
receives: the control plane verifies console tokens and the service token, the agent runtime
verifies the caller's token, and `baton-api-mcp` verifies tokens for role-restricted tools. Any
OIDC provider works; the compose stack uses Keycloak.

## Baton console sign-in

The console signs people in with OpenID Connect, Authorization Code with PKCE, as a public client.
The Mateu client in the browser runs the flow and sends the access token on every call; the control
plane only validates it. The provider is configured in the control plane's
`application.properties`:

```properties
mateu.auth.providers=baton
mateu.auth.providers.baton.type=oidc
mateu.auth.providers.baton.label=Sign in
mateu.auth.providers.baton.icon=key
mateu.auth.providers.baton.issuer=${BATON_OIDC_ISSUER:http://localhost:8180/realms/baton}
mateu.auth.providers.baton.client-id=${BATON_OIDC_CLIENT_ID:baton-console}
mateu.auth.providers.baton.scopes=openid profile email
mateu.auth.login-on-start=true
```

The client (`baton-console` by default) must be a public client with the standard flow, PKCE
`S256`, and the console's address in its redirect URIs and web origins.

## Baton console authorization

Every console call (`/mateu/**`, except the files the page loads before sign-in) needs a valid
access token carrying the admin role, `BATON_ADMIN_ROLE` (default `baton-admin`). Being signed in
is not enough: the console can replace model keys and edit system prompts. A missing or invalid
token answers 401, which makes the console sign in again.

- Roles are read from the claim path `BATON_OIDC_ROLES_CLAIM` (default `realm_access.roles`, for
  Keycloak realm roles; `roles` or `groups` for most other providers). A list or a space- or
  comma-separated string both work.
- The signing keys are fetched from `BATON_OIDC_JWKS_URI`; the token's `iss` must equal
  `BATON_OIDC_ISSUER`.

The two can name the provider differently. In compose the browser reaches Keycloak at
`localhost:8180` and the services at `keycloak:8180`; Keycloak is started with
`KC_HOSTNAME=http://localhost:8180`, so every token says `iss: http://localhost:8180/realms/baton`.
So `BATON_OIDC_ISSUER` is the browser's address and `BATON_OIDC_JWKS_URI` the internal one.

The page itself, its static files, `/actuator/**` (health, info, prometheus) and the GitOps webhook
(verified by its HMAC signature) need no token.

## Baton agent runtime authorization

`/ai/api/**` (chat) and `/a2a/**` (A2A) need a valid bearer token. The agent runtime verifies it
itself (`TokenVerifier`):

- signature against the keys at `BATON_OIDC_JWKS_URI` (RS256/384/512, ES256/384, PS256);
- `exp` and `sub` present and valid;
- `iss` equal to `BATON_OIDC_ISSUER`, when set;
- the audience `BATON_OIDC_AUDIENCE`, when set.

If `BATON_OIDC_JWKS_URI` is not set, every chat and A2A request is refused (401). The A2A Agent
Card (`/a2a/{agentId}/.well-known/agent-card.json`) stays public.

`BATON_USER_ROLE` (property `baton.security.user-role`) names the role a person needs to talk to
an agent; a valid token without it gets 403. Empty (the default) lets anyone with a valid token
chat. The compose realm has a `baton-user` role for this purpose, but compose does not set
`BATON_USER_ROLE`.

The caller's token is passed to the agent's MCP servers as each server's `callerToken` says (see
"Baton token exchange"), and forwarded to peer agents, so they act for the same person; its `sub`,
roles and tenant decide routes and budgets.

## The Baton service token

The control plane's `/internal/**` API hands running services their configuration, including model
API keys and API secrets in the clear. Every call to it must carry the header
`X-Baton-Service-Token` with the value of `BATON_SERVICE_TOKEN`, the same on the control plane, the
agent runtime and `baton-api-mcp`. The comparison is constant-time.

If `BATON_SERVICE_TOKEN` is not set on the control plane, `/internal/**` refuses everything (401,
"internal endpoints are closed"). Generate a value with `openssl rand -hex 32`.

Keep `/internal/**` off any public route. The compose proxy answers 404 for `/internal/*`, and the
services talk to each other directly on the compose network.

## Baton workflow endpoints security

Two control-plane endpoints under `/internal/` do not use the service token:
`/internal/workflow-agents` (read by the EventConductor engine) and
`/internal/workflow-agent-executions/**` (used by the workflow worker). They need a client-credentials
JWT, checked by `WorkflowJwtAuthenticationFilter`:

- RS256 signature against `BATON_OIDC_JWKS_URI`, `iss` equal to `BATON_OIDC_ISSUER`, not expired;
- `aud` contains `BATON_WORKFLOW_AUDIENCE` (default `workflow-agent-executor`);
- `azp` equals `BATON_WORKFLOW_CLIENT_ID` (default `workflow-agent-executor`);
- `realm_access.roles` contains `workflow-agent-executor`.

In the compose realm, the confidential client `workflow-agent-executor` has a service account with
that realm role and an audience mapper that adds `workflow-agent-executor` to `aud`.

The workflow worker checks the same kind of token on its own A2A endpoint. Its operator endpoints
(`/internal/workflow-agent-executions` on the worker, used by the console's Workflow agent
executions page with the operator's own token) need a token with audience `account` and the realm
role `baton-admin`.

## Baton api-mcp tool authorization

The MCP endpoints of `baton-api-mcp` (`/{id}/mcp`, `/{id}/sse`) do not require a token. A tool with
`requiredRoles` checks the caller's token, forwarded in the `Authorization` header: it must verify
(same rules as the agent runtime, with `baton-api-mcp`'s `BATON_OIDC_*` settings) and carry at least
one of the roles; otherwise the tool answers "Not allowed" as an error result.

When `baton-api-mcp` has no `BATON_OIDC_JWKS_URI`, tools with `requiredRoles` are not mounted at
all; tools without roles still are. Tools without roles can be called by anyone who can reach the
service, so keep it on an internal network or behind your own authentication.


### Credentials to the APIs themselves

How `baton-api-mcp` authenticates to each API is set per entry (see
[Catalogues](/catalogues/apis-as-mcp/#authentication)). Its one secret is stored encrypted in the control
plane and reaches `baton-api-mcp` over the service-token-protected `/internal/**` API; it is never
logged. `FORWARD_CALLER` passes the MCP caller's own `Authorization` header to the API, so the API
checks the caller itself: only use it with APIs that trust the same identity provider, since the
caller's token is shown to them. OAuth2 client-credentials tokens are kept in memory only.

## Baton token exchange

Forwarding a person's token as it came lets the receiver check who is calling, but also lets it
reuse the token against anything else that accepts it. Token exchange (OAuth 2.0 Token Exchange,
RFC 8693) trades the token at the identity provider for one meant for a single audience: the same
person and roles, accepted by that service alone.

| Where | Setting | What happens |
|---|---|---|
| Agent runtime → MCP server | the server's `callerToken: EXCHANGE` and `tokenAudience` | The agent exchanges the caller's token for `tokenAudience`, as the client `BATON_TOKEN_EXCHANGE_CLIENT_ID` / `_CLIENT_SECRET` at `BATON_TOKEN_EXCHANGE_TOKEN_URL`. Without that client, or if the exchange is refused, the server gets no token and is skipped for the prompt. `FORWARD` (the default) sends the token as it came; `NONE`, nothing. |
| api-mcp → API | the API's auth `TOKEN_EXCHANGE` with `tokenUrl`, `clientId`, `audience` and the client secret | api-mcp exchanges the token of whoever called the tool for `audience`. |
| Workflow worker → MCP server | the server's `callerToken: EXCHANGE` and `tokenAudience` | **On behalf of the person who started the process.** The worker exchanges the task's engine-signed assertion (EventConductor task assertions) for `tokenAudience`, as its own client. See [Workflows on behalf of the initiator](#baton-workflows-on-behalf-of-the-initiator). Unset or `FORWARD`: the worker's own identity, as before; `NONE`: nothing. |

Exchanged tokens are cached per caller and audience until 30 seconds before they expire, keyed by
a hash of the caller's token. Flows have no person's token to exchange (they run later, as
EventConductor's client): they use the API's own credential, and the run records who started it.

### Baton workflows on behalf of the initiator

A durable workflow runs long after the person who started it signed in: there is no token of theirs
to forward, and EventConductor never stores one. Instead, with task assertions on in the engine
(`workflow.security.task-assertions.enabled`), every agent task arrives with a short-lived JWS the
engine signs: which task, for which process, and its initiator (subject, roles, scopes). For an MCP
server set to `callerToken: EXCHANGE`, the workflow worker exchanges that assertion
(`subject_token_type` `urn:ietf:params:oauth:token-type:jwt`) for a token for `tokenAudience`:

```
engine ──task + assertion──▶ workflow worker ──token for api-mcp, as the initiator──▶ api-mcp
   (checks requiredRoles against the person's roles) ──TOKEN_EXCHANGE for the API──▶ the API
   (checks the token's audience and the use case's roles)
```

- The assertion is kept in memory only, until it expires; it is never written to the workflow
  store. A worker that restarts mid-task has none for that task.
- No fallback: without an assertion, an audience, an exchange client or the IdP's consent, the step
  fails (`TokenUnavailable`) rather than call the tool as the worker.
- The worker's client is `baton.workflow.token-exchange.*` (`token-uri`, `client-id`,
  `client-secret`), by default its identity client (`baton.workflow.identity.*`).
- The worker's client may exchange for `tokenAudience`. The compose realm has it for api-mcp:
  `workflow-agent-executor` with standard token exchange and an audience mapper for `baton-api-mcp`.
- The identity provider must also trust the engine as an issuer of subject tokens (the engine's
  `/workflow/.well-known/jwks.json`). That comes with EventConductor's token-exchange release and is
  not in the compose realm yet.

Not yet: the engine-mediated exchange (`POST /workflow/api/worker/token-exchange`, for setups where
only the engine is a client of the IdP) and verifying the assertion in the worker itself before the
task runs (the IdP verifies it at the exchange). Both come with EventConductor's next release.

### Keycloak setup for Baton token exchange

Keycloak 26.2 or later (standard token exchange). The compose realm has it for the agent runtime
and api-mcp:

- the confidential clients `baton-agent` and `baton-api-mcp`, with "Standard token exchange"
  enabled (`standard.token.exchange.enabled`);
- audience mappers on `baton-console`, so a person's token includes `baton-agent` and
  `baton-api-mcp` in `aud`: Keycloak exchanges only a token whose audience includes the client
  asking.

For each service that should receive exchanged tokens, make its audience available to the client
that asks: an audience mapper (`included.client.audience` = the service's client id) on
`baton-agent` for an MCP server, on `baton-api-mcp` for an API. Keycloak refuses any other
audience ("Requested audience not available"). Tokens that reach the agent from another client
(an app calling the chat API) need `baton-agent` in their audience too.

Verified against Keycloak 26.8: the exchanged token carries only the requested `aud`, the same
user and realm roles, and `azp` the exchanging client.

## Baton operations gateway authorization

`POST /ops/{api}/{tool}` on `baton-api-mcp` is how flows call catalogued operations. A call needs:

- a verified token with the role `BATON_OPS_REQUIRED_ROLE` (default `flow-runner`), and one of the
  tool's `requiredRoles` when it has any; with no token verification configured every call is 503;
- the header `X-Baton-Flow` naming an enabled Baton flow whose saved definition calls that very
  operation (Baton stamps it on publication; see [Which operations a flow may call](/guides/flows/#which-operations-a-flow-may-call)). `BATON_OPS_FLOW_GRANTS_ENABLED=false` turns this check off.

Runs started from the console record who started them (`flow_run`, and the process variable
`batonStartedBy`); see [Running a Baton flow](/guides/flows/#running-a-baton-flow).

## Baton Keycloak realm example

`deploy/compose/keycloak/realm-baton.json` is a working realm `baton`:

- realm roles `baton-admin`, `baton-user`, `baton-activity-admin`, `workflow-agent-executor`,
  `flow-runner`;
- client `baton-console`: public, standard flow, PKCE `S256`, redirect URIs
  `http://localhost:8480/*` and `http://localhost:8110/*`, with audience mappers adding `baton-agent` and
  `baton-api-mcp` to `aud`;
- clients `baton-agent` and `baton-api-mcp`: confidential, standard token exchange on, secrets
  `dev-baton-agent-secret` and `dev-baton-api-mcp-secret` (see "Baton token exchange");
- client `eventconductor-flows`: confidential, service account with realm role `flow-runner`,
  secret `dev-eventconductor-flows-secret` (Baton flows);
- client `workflow-agent-executor`: confidential, service accounts only, secret
  `dev-workflow-agent-executor-secret`, audience mapper `workflow-agent-executor`;
- user `dev` / `dev` with `baton-admin`, `baton-user` and `baton-activity-admin` (so the support
  view can be tried locally);
- `sslRequired: none`, access tokens valid for 900 seconds.

## Baton Claude Code authorization

A [Claude Code account](/catalogues/claude-code-accounts/) is one person's subscription and runs a
shell on the server, so it is guarded more tightly than an agent:

- The control plane resolves an agent that runs on it only for the account's `owner` (the token's
  `preferred_username` or `sub`). Anyone else, whatever route sent them, is refused.
- `baton-claude-code` verifies the caller's token itself, like the agent runtime, and checks the
  owner again. A peer agent forwards the original caller's token, so A2A gets the same check.
- A Baton service's token (`service-account-…`, e.g. a flow step) is refused unless the account
  sets `allowServiceCallers`.
- The image runs as a non-root user, writing only to its `/workspaces` volume. Claude Code's
  environment holds only `HOME`, `PATH`, the OAuth token and the GitHub token.
- `/internal/claude-code-accounts` hands out the tokens in the clear, behind the service token,
  as the other `/internal/**` endpoints. `baton-claude-code` itself is never published: in compose
  it has no port on the host.

`permissionMode` and the tool lists bound what Claude Code may do without asking; with no one to
ask, anything else is refused. `BYPASS_PERMISSIONS` removes that bound.

**Agent activity.** A person sees and controls only the background tasks of the accounts they own,
and `baton-claude-code` enforces it, whatever the console shows. Everyone's tasks need
`baton-activity-admin` (`BATON_ACTIVITY_ADMIN_ROLE`): a role of its own, because `baton-admin`
(the console) is held by whoever edits catalogues, and seeing what other people's Claude Code is
working on is more than that. An activity administrator may pause, resume and cancel anyone's
task, each recorded in the task's history with their name; asking for a task in someone's name and
answering their task's question stay the owner's. See [Agent activity](/guides/agent-activity/).

## Before running Baton in production

The compose stack is for development. Before anything shared:

- Replace every value in `.env.example`: `BATON_CRYPTO_KEY` (`openssl rand -base64 32`),
  `BATON_SERVICE_TOKEN` (`openssl rand -hex 32`), `BATON_WORKFLOW_CLIENT_SECRET` (and the same
  secret in the realm). Set `BATON_DB_PASSWORD` and `KEYCLOAK_ADMIN_PASSWORD`, which default to
  `baton` and `admin`.
- Keep `BATON_CRYPTO_KEY` safe and backed up separately from the database: without it the stored
  credentials cannot be decrypted, and there is no re-wrapping on rotation.
- Run Keycloak in production mode (not `start-dev`), with TLS, `sslRequired` other than `none`,
  without the `dev` user, and with your own redirect URIs.
- Serve the console over HTTPS (the compose Caddyfile has `auto_https off`).
- Do not publish ports you do not need: compose publishes Ollama (11434) and `baton-api-mcp` (8113)
  to the host.
- `/a2a/**` is meant for agents inside your network; the compose proxy answers 404 for it. If you
  expose it, every agent becomes callable by anyone with a valid token.
- Set `BATON_USER_ROLE` if not everyone with a token in your realm may chat.
- Set `BATON_GITOPS_WEBHOOK_SECRET` when using the GitHub webhook.
- Enable security on the EventConductor engine (compose sets `SECURITY_ENABLED: "false"`).
- Keep `BATON_CAPTURE_CONTENT=none` unless traces may hold conversation content (`redacted` masks
  e-mails, phones, cards, IBANs and national ids; `full` keeps everything).
- Back up the control plane's database: it holds the only copy of the encrypted credentials.
