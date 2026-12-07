# Baton video series — plan

**Goal.** Short chapters (2–4 min each), one aspect of Baton at a time, in the same series format as the
Mateu and EventConductor ones: "Baton in N minutes". Each chapter is linked from the docs page of its
topic and can be re-rendered whenever the product changes. English only (owner, 2026-12-05).

## Production rules (same as the Mateu and EventConductor series)

1. **Nothing drawn by hand.** Every screen is Baton really running: the console (Mateu UI at
   `http://localhost:8480`) filmed with Playwright, real agents answering on a real model, real terminal
   output. YAML and code on screen are the files that produced the screen next to them. A chapter is
   also a test: if it cannot be recorded, something is broken — it goes under *Blockers found* and is
   fixed in the product before recording.
2. **Claims match the product.** Opt-in is said to be opt-in (GitOps, EventConductor, the Claude Code
   runner, SMTP for task notifications); nothing unreleased is shown as available; stand-ins are named
   as stand-ins. No customer names. Baton is 0.x: say so where formats may change.
3. **The model.** Planned: the compose stack's own local model (Ollama, `qwen2.5:3b` + `nomic-embed-text`).
   Changed for chapter 1 (2026-12-07): the recording machine was too loaded for the local chat model to answer
   reliably on camera, so the chat model is **Claude Haiku 5.5 through the Anthropic API** (`claude-haiku-5-5`,
   a cheap model), set with the `BATON_SEED_LLM_*` variables in the video stack's `.env` (the key comes from
   the environment, never on screen, never committed). It is labelled on screen as such, and the narration
   still says the quickstart's default is local with no API key. Embeddings stay on the stack's local Ollama.
   Answers are real (not scripted); a take whose answer is wrong is re-recorded, never edited. The wait for
   an answer may be sped up, and the screen says so.
4. **One pipeline, deterministic.** A copy of the EventConductor pipeline
   (`eventconductor/media/video-series`) in `media/video-series`: HTML title/diagram scenes in the
   series' visual language, console footage frame by frame (paused Playwright clock, 1920×1080, 30 fps),
   H.264, **no music**.
5. **Voice.** Kokoro `af_heart` (female, EN), the same voice as the other series. Each scene lasts as long
   as its narration. EN `.srt` sidecar.
6. **Secrets never on screen.** API keys and the Claude Code OAuth token are typed by the owner (or come
   from `.env`) before recording; credential fields only ever show `set` / `missing`.
7. **Publishing.** The owner's channel, a new playlist "Baton in N minutes". Upload unlisted, check,
   then public; embed each chapter in its docs page; email the links.

## Chapters

App: the compose stack (`deploy/compose`, `docker compose up --build`), started fresh (`down -v`) for
chapters that show the first-start seed. Docs paths are under `doc/src/content/docs/`.

| # | Title | What is recorded (real footage) | Docs page |
|---|---|---|---|
| 1 | **Baton in 3 minutes** | The problem (HTML) → the console: Agents, the seeded *Assistant*, Preview resolved configuration → the chat panel answering with a tool/search shown → a route sending a role to another agent → a budget → the YAML of the same agent (GitOps) → the pieces (HTML architecture) | `index.mdx`, `guides/introduction.md` |
| 2 | **Up and running** | `docker compose up --build` (terminal, real output, cut), sign in as `dev`, what the first start seeds (Models, RAG `baton-docs`, Agent `assistant`), first question in the chat | `guides/quickstart.md` |
| 3 | **Your first agent** | The travel-policy tutorial: RAG source + Ingest text + Try a query, the agent, Preview resolved configuration, the answer quoting the policy; the same through `curl … /ai/api/agent/stream` | `tutorials/first-agent.md` |
| 4 | **Tools are MCP** | MCP servers catalogue, Test connection, ticking a server on an agent, the chat panel showing the tool call | `catalogues/mcp-servers.md` |
| 5 | **A REST API as tools** | APIs as MCP: import an OpenAPI document, pick operations, the API served at `api-mcp:/{id}/mcp`, an agent calling it | `tutorials/rest-api-as-tools.md` |
| 6 | **A SOAP service as tools** | Same with a WSDL | `tutorials/soap-service-as-tools.md` |
| 7 | **Who answers: routes and guardrails** | Routes by role/tenant/screen/channel, priorities, guardrail agents before/after, a refused answer | `guides/routing-guardrails-budgets.md` |
| 8 | **Budgets and usage** | Budgets per agent/model/user/tenant, a spent budget refusing with its sentence (409) | `catalogues/routes-and-budgets.md` |
| 9 | **The catalogue in Git** | GitOps: the YAML files, a change merged, the console showing the entry as Git-owned | `guides/gitops.md` |
| 10 | **Secure by default** | Keycloak sign-in, the console's role, write-only credentials, every service checking the caller's token, the internal endpoints closed at the proxy | `guides/security.md` |
| 11 | **Agents inside business processes** | EventConductor: an `AGENT` step run by the durable worker, Workflow executions page; Flows *(unreleased until PR #12 is merged — record after)* | `guides/eventconductor.md`, `guides/flows.md` |
| 12 | **Your own Claude Code, remotely** | A Claude Code account (owner, repositories; token typed by the owner off camera), an agent on it, a chat turn editing a repository, `/task` running in the background, `/tasks`, the notification *(unreleased until the Claude Code branch is merged)* | `tutorials/remote-claude-code.md` |
| 13 | **Baton end to end: every option and what it does to the data plane** | *Deep dive, 15–20 min, with YouTube chapters; record once #12–#15 are merged.* One running example built up step by step: a support assistant. Each option is set in the console and checked in Preview resolved configuration. Then a real call to the data plane shows its effect: the chat panel, or `curl` to `/ai/api/agent/stream`, with the `api-mcp` and agent logs. Split screen: control plane on the left, data plane on the right. Options covered: models, MCP servers, REST and SOAP APIs as MCP, RAG sources, the agent's prompt and tools, routes by role, tenant, screen and channel, guardrails before and after (a refused answer), budgets (the 409 sentence), GitOps (the same change made through YAML), and security (the token checked on every hop). Once merged: flows, Claude Code accounts, conversations and state, and workload identity. It closes on the architecture diagram, with each option mapped to where it acts. | `index.mdx`, `guides/architecture.md` |

Pilot: chapter 1, then chapter 2. They fix style, pacing and how the local model behaves on camera.
Chapters 1–12 are the building blocks of chapter 13, the end-to-end tour.

## Published

Playlist "Baton in N minutes": https://www.youtube.com/playlist?list=PLeaZb1ZpJK04 (channel shared with the
Mateu, EventConductor and modux series).

| # | Video | Embedded in |
|---|---|---|
| 1 | https://youtu.be/JscZ2SeaXXY (3:18, 2026-12-07) | docs home (`index.mdx`) |

## Blockers found

Chapter 1 (2026-12-07): nothing blocked a take. Noticed while recording, not fixed (not in the take):

- At a 1440×810 window, the chat panel's expanded mode overlaps the page next to it (the page's ⋯ menu
  sits over the form's index). The normal panel width is fine, so chapter 1 uses that.
- The local chat model was not usable on camera on the recording machine (load), hence rule 3's change.
