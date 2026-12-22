# Baton

[![Tests](https://raw.githubusercontent.com/miguelperezcolom/ai-baton/test-report/tests.svg)](https://github.com/miguelperezcolom/ai-baton/tree/test-report)
[![Coverage](https://raw.githubusercontent.com/miguelperezcolom/ai-baton/test-report/coverage.svg)](https://github.com/miguelperezcolom/ai-baton/tree/test-report)

Baton is an open-source platform to govern and run AI agents. You declare the models, MCP servers,
APIs, RAG sources and agents in one control plane, and Baton runs the agents: in a chat, over A2A,
or as a step of a business process in [EventConductor](https://github.com/miguelperezcolom/eventconductor).

- **Catalogues.** Models (Anthropic, OpenAI, any OpenAI-compatible server such as Ollama or vLLM),
  MCP servers, REST (OpenAPI) and SOAP (WSDL) services exposed as MCP tools, pgvector RAG sources, agents, routes and
  token budgets. You edit them in a web console built with [Mateu](https://github.com/miguelperezcolom/mateu),
  or keep them as YAML in Git (GitOps).
- **Agent runtime.** Each request is resolved to an agent through the routes. The agent gets its
  model, tools, RAG sources and peer agents, with input/output guardrails and budgets applied.
  Answers stream to the console's chat panel, and agents call each other over A2A.
- **APIs as MCP.** Point Baton at an OpenAPI document or a WSDL (by URL, pasted or uploaded), tick
  the operations to offer, and any MCP client can call them as tools. Bearer, API key, basic,
  OAuth2 client credentials, the caller's own token (as it came or exchanged for the API's
  audience, RFC 8693) or WS-Security; each tool can be restricted to roles.
- **Workflows.** Agents with an output schema are published to EventConductor's `AGENT` step and run
  by a durable worker. The process gets JSON it can branch on.
- **Flows.** Automations drawn in the console (EventConductor's graph editor) or kept in GitOps:
  triggers, agents, catalogued API operations (called through Baton, which holds the credentials),
  branches. Baton publishes them to EventConductor through Git and runs them from the editor.
- **Secure by default.** OIDC sign-in, role checks in every service, encrypted credentials, and a
  service token between the services. No gateway is needed.

## Try it

You need Docker. Everything runs locally, the models included, so no API key is needed.

```bash
git clone https://github.com/miguelperezcolom/ai-baton.git
cd ai-baton/deploy/compose
cp .env.example .env
docker compose up --build
```

Open http://localhost:8480 and sign in as `dev` / `dev`. On the first start Baton creates a model,
a RAG source with its own documentation, and an assistant that uses both. The chat button in the
menu opens the assistant. The first start also downloads two Ollama models (about 2 GB).

To use Claude instead of the local model, set these in `.env` before the first start (or edit the
model in the console later):

```bash
BATON_SEED_LLM_PROVIDER=ANTHROPIC
BATON_SEED_LLM_MODEL=claude-sonnet-5-5
BATON_SEED_LLM_BASE_URL=
BATON_SEED_LLM_API_KEY=sk-ant-...
```

### With EventConductor

```bash
docker compose -f compose.yaml -f compose.eventconductor.yaml up --build
```

This adds Redpanda, the EventConductor engine (http://localhost:8105) and Baton's workflow
worker. It also publishes a `ticket-triage` agent from `eventconductor/catalogue`. The
`support-ticket` workflow calls that agent and branches on its answer:

```bash
curl -X POST http://localhost:8105/workflow/api/processes -H 'Content-Type: application/json' \
  -d '{"definitionId":"support-ticket","businessKey":"TICKET-1001","variables":{"ticketId":"TICKET-1001",
       "customer":"Acme Corp","subject":"Cannot log in","body":"None of our users can log in since 8am. We cannot work at all."}}'
```

See [EventConductor](doc/src/content/docs/guides/eventconductor.md).

The same compose file adds a flow, `support-to-helpdesk`: the agent triages the ticket, a
catalogued Helpdesk API (a stand-in in compose) opens it for the team the agent chose, and the
flow branches on urgency. Open Flow editor in the console, choose it, Load, give it Run variables
and press Run now. See [Flows](doc/src/content/docs/guides/flows.md).

## Architecture

| Service | Port | What it does |
|---|---|---|
| `baton-control-plane` | 8110 | Console, catalogues, GitOps, usage and budgets, the workflow agent catalogue |
| `baton-agent` | 8095 | Chat (`/ai/api/agent/stream`) and A2A (`/a2a/{agentId}`). With the `workflow` profile it is the durable worker for EventConductor (8096) |
| `baton-api-mcp` | 8113 | Each API in the catalogue as an MCP server at `/{id}/mcp` and `/{id}/sse` |
| `baton-claude-code` | 8120 | Runs Claude Code with a person's own Claude subscription, for the agents that use a [Claude Code account](https://baton.mateu.io/catalogues/claude-code-accounts/). Opt-in in compose: `--profile claude-code` |

In compose, Caddy serves the console and the chat on one address, Keycloak is the identity
provider, PostgreSQL with pgvector stores the catalogues and the RAG vectors, and Ollama serves the
models.

## Documentation

Published at **https://baton.mateu.io**. It is an Astro Starlight site in [`doc/`](doc); run it locally:

```bash
cd doc && npm install && npm run dev
```

Start with:

- [Introduction](doc/src/content/docs/guides/introduction.md) and [Architecture](doc/src/content/docs/guides/architecture.md)
- [Quickstart](doc/src/content/docs/guides/quickstart.md) and [a tour of the console](doc/src/content/docs/guides/console.md)
- Tutorials: [your first agent](doc/src/content/docs/tutorials/first-agent.md), [a REST API as tools](doc/src/content/docs/tutorials/rest-api-as-tools.md), [a SOAP service as tools](doc/src/content/docs/tutorials/soap-service-as-tools.md), [a knowledge base](doc/src/content/docs/tutorials/knowledge-base.md)
- [Catalogues](doc/src/content/docs/catalogues/index.md)
- Guides: [routing, guardrails and budgets](doc/src/content/docs/guides/routing-guardrails-budgets.md), [GitOps](doc/src/content/docs/guides/gitops.md), [security](doc/src/content/docs/guides/security.md), [EventConductor](doc/src/content/docs/guides/eventconductor.md), [flows](doc/src/content/docs/guides/flows.md)
- Reference: [configuration](doc/src/content/docs/reference/configuration.md), [HTTP API](doc/src/content/docs/reference/http-api.md), [troubleshooting](doc/src/content/docs/reference/troubleshooting.md)

The same pages are bundled into the control plane and seeded into the `baton-docs` RAG source, so
the default assistant can answer questions about Baton.

## Building

Java 21 and Maven:

```bash
mvn verify
docker build --build-arg MODULE=baton-agent -t baton-agent .
```

Images for `linux/amd64` and `linux/arm64` are published to GHCR from `main` and from version tags:
`ghcr.io/miguelperezcolom/baton-control-plane`, `baton-agent`, `baton-api-mcp` and `baton-claude-code`.

### What CI downloads from Maven

Maven Central answers `429 Too Many Requests` to GitHub's runners, which share their addresses with everybody else's.
CI asks it for as little as possible, with nothing of our own to keep running:

1. **One shared local repository.** The build of `main` saves `~/.m2/repository` in GitHub's cache when a `pom.xml`
   changes. Pull requests and the image builds only read it.
2. **Google's mirror of Maven Central first**, and Central for what the mirror does not have yet.
3. **Retries.** A 429 is waited out, up to 8 times, instead of failing the job.

- **A new job that runs Maven** adds `- uses: ./.github/actions/maven` after `setup-java`, without `cache: maven`: that
  one saves a copy per pull request, and those evict the shared one.
- **A new image that runs Maven** also needs the `maven-repo` build context, as in `ci.yml` and the `Dockerfile`.
- **Our own runner.** While the repository variable `PR_RUNNER` holds its labels, such as `["self-hosted","hetzner"]`, the
  pull requests of this repository run there, with a local repository of its own. Delete the variable before removing the
  machine: a job waits for a runner that is not there. Forks and everything published always use GitHub's.
- **The mirror down or closed?** Delete its profile from `.github/actions/maven/settings.xml`.

`mvn` on your machine is not affected. `docker build` uses the mirror and the retries too.

## Status

Baton is young (0.x). The catalogue formats and settings may still change between minor versions.

## License

[Apache License 2.0](LICENSE)
