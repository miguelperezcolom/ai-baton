---
title: "APIs as MCP"
description: "Serve chosen operations of a REST or SOAP API as MCP tools, with per-API authentication."
---

## APIs as MCP catalogue

An existing REST or SOAP API, of which you choose operations to offer as tools. `baton-api-mcp`
reads this catalogue every 30 seconds and serves each usable entry as an MCP server at
`http://<api-mcp>:8113/{id}/mcp` (Streamable HTTP) and `/{id}/sse` (SSE).

| Field | Meaning |
|---|---|
| `kind` (YAML: `apiKind`) | `REST` (described by an OpenAPI 3 document, JSON or YAML) or `SOAP` (described by a WSDL 1.1). |
| `baseUrl` | Where calls go. Optional: when empty, REST uses the first absolute server in the OpenAPI document and SOAP uses the WSDL's service address. |
| `specUrl` | Where the document is fetched from. |
| document | The document itself, pasted or uploaded in the console (YAML: `spec`). When present it is used instead of fetching `specUrl`; `specUrl` is then only the base for relative imports in a WSDL. One of the two is required. |
| authentication | How Baton authenticates to the API (below). |
| `description` | Sent to MCP clients as the server's instructions. |
| secret | The one secret the authentication needs, encrypted and write-only. Type a new one in "New secret" and save (or use "Replace credential"); an empty field keeps the stored one. In YAML, `credentialEnv`. |
| tools | The API's operations, each ticked or not. Only ticked ones are offered. |

Each tool has `operation` (REST: `GET /orders/{id}`, method and path as the spec declares them;
SOAP: `PortName/Operation`), `toolName` (unique within the API), `exposed` (ticked), `description`
(required for an exposed tool: it is what the model reads to decide whether to call it) and
`requiredRoles` (empty means anyone).

"Import operations" reads the document as it is in the form (so a newly pasted or uploaded version
can be imported before saving) and adds the operations not yet in the table, unticked, with the
spec's summary as a starting description. Tick the ones to offer, check their descriptions, then
save. Re-importing after the API changes adds the new operations and leaves your choices alone.

An entry is served only when it is enabled and has at least one ticked tool. A tool whose operation
is no longer in the document is dropped. A tool with `requiredRoles` is served only when
`baton-api-mcp` can verify tokens (`BATON_OIDC_JWKS_URI` set); the caller's token must then carry
one of the roles.

### Authentication

| Type | What is sent | Fields | Secret |
|---|---|---|---|
| `FROM_SPEC` (REST default) | Where the OpenAPI document's first security scheme says: an API-key header, query parameter or cookie; otherwise `Authorization: Bearer <secret>` (or the secret as stored when it contains a space, such as `Basic abc`). | | the key or token |
| `NONE` (SOAP default) | Nothing. | | |
| `BEARER` | `Authorization: Bearer <secret>` | | the token |
| `API_KEY` | The secret in a header, query parameter or cookie. | `keyName`, `keyIn` (`HEADER`, `QUERY`, `COOKIE`) | the key |
| `BASIC` | `Authorization: Basic base64(username:secret)` | `username` | the password |
| `OAUTH2_CLIENT_CREDENTIALS` | A token from the token endpoint (client credentials grant), as `Authorization: Bearer`. Cached until 30 s before it expires, and fetched again once if the API answers 401. | `tokenUrl`, `clientId`, `scope` (optional) | the client secret |
| `FORWARD_CALLER` | The `Authorization` header the MCP client sent to `baton-api-mcp`, passed on as it is. A call without one is refused. Use it when the API trusts the same identity provider as Baton. | | |
| `TOKEN_EXCHANGE` | The caller's token exchanged at the token endpoint (RFC 8693, as client `clientId`) for one meant for `audience` only, as `Authorization: Bearer`: the API sees the same person, and the token is useless anywhere else. Cached per caller until 30 s before it expires. A call without a caller token is refused. | `tokenUrl`, `clientId`, `audience`, `scope` (optional) | the client secret |
| `WS_SECURITY` (SOAP only) | A WS-Security `UsernameToken` (password text) in the SOAP header. | `username` | the password |

Only the secret is encrypted; the other fields are plain configuration.

### REST and SOAP calls

REST: parameters are flat arguments named as in the spec; a request body is a `body` argument.

SOAP: the model fills in one object whose properties are the request element's children (for
document/literal wrapped, the operation's parameters) and gets the response element back as JSON.
Supported: SOAP 1.1 and 1.2 (1.1 is preferred when a service offers both), document/literal
(wrapped or bare) and rpc/literal, with `xsd:import`/`xsd:include` and `wsdl:import` followed when
the WSDL was fetched from a URL. rpc/encoded is refused. A SOAP fault is returned to the model as an
error with the fault's message.

Responses longer than 60,000 characters are truncated; calls time out after 45 seconds.

To give an agent these tools, catalogue the endpoint as an MCP server and tick it on the agent.
Note the chat runtime's SSE path behaviour described under "MCP servers catalogue".

### Operations gateway: the same tools without a model

`baton-api-mcp` also serves every exposed tool to programs, so that a workflow can call a catalogued
operation directly (see [Flows](/guides/flows/)):

```
POST http://<api-mcp>:8113/ops/{apiId}/{toolName}
Authorization: Bearer <token>
Content-Type: application/json

{"id": "B-1", "verbose": true}
```

The body holds the tool's arguments, as for the MCP tool. Baton adds the API's credential and makes
the call. The response has the API's own HTTP status, so a caller retries a 5xx and not a 4xx as if
it had called the API itself, and this body:

```json
{"ok": true, "status": 200, "body": {"id": "B-1", "leadName": "Ada"}}
```

`body` is the API's JSON (or its text when it is not JSON; for SOAP, the response element as JSON).
A failed answer adds `"error"`. When no answer came (timeout, refused connection, a credential that
could not be obtained) the status is 502 and `"status": 0`. Answers are not truncated.

`GET /ops` lists the operations the caller may call, each with its `path` and `inputSchema`.

Callers need a token that `baton-api-mcp` can verify, carrying the role `flow-runner`
(`BATON_OPS_REQUIRED_ROLE`) and, for a tool with `requiredRoles`, one of those too. With no token
verification configured (`BATON_OIDC_JWKS_URI` unset) the gateway answers 503 to every call.
