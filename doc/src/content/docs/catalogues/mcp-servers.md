---
title: "MCP servers"
description: "MCP servers that someone else runs, whose tools Baton agents may use."
---

## MCP servers catalogue

An MCP server somebody else runs. Baton does not store its tool list: the agent asks the server
for its tools each time it connects.

| Field | Meaning |
|---|---|
| `url` | Absolute http(s) URL of the server. With no path (`http://crm:8108`) the transport's usual endpoint is used: `/sse` for `SSE`, `/mcp` for `STREAMABLE_HTTP`. With a path (`http://api-mcp:8113/orders/mcp`) that path is the endpoint. |
| `transport` | `SSE` or `STREAMABLE_HTTP`. |
| `timeoutSeconds` | Default 60. |
| `description` | For people reading the catalogue. |
| `callerToken` | What the server receives of the caller's token: `FORWARD` (default, the token as it came), `EXCHANGE` (a token exchanged for `tokenAudience` only, RFC 8693) or `NONE`. See [Token exchange](/guides/security/#baton-token-exchange). In a durable workflow, `EXCHANGE` means on behalf of the person who started the process; unset, the worker's own identity. |
| `tokenAudience` | `EXCHANGE`: who the exchanged token is for (in Keycloak, the server's client id). |

"Test connection" probes that endpoint with a `GET`.

How each runtime connects:

- The chat agent runtime opens a new connection to every MCP server for every prompt, with the
  entry's transport and endpoint, a 5-second connect timeout and `timeoutSeconds` as the request
  timeout. It sends the caller's token as `callerToken` says: as it came, exchanged for the
  server's audience, or not at all, so the server can apply its own authorization. A server that
  does not connect, or whose token cannot be exchanged, is skipped and the agent answers with fewer
  tools.
- The workflow worker uses the entry's transport, endpoint and `timeoutSeconds` too. It authenticates
  with its own client-credentials token.

If a server exposes an MCP prompt named `system-context`, its text is added to the agent's system
prompt.
