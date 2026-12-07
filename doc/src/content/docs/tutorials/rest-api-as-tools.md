---
title: "Expose a REST API as tools"
description: "Turn chosen operations of an OpenAPI-described REST API into MCP tools, with authentication, and give them to an agent."
---

Most organisations already have the APIs their agents need. With **APIs as MCP**, Baton reads an
API's OpenAPI document and lets you choose which operations to offer. `baton-api-mcp` then serves
them as an MCP server, so no MCP server has to be written for each API.

## 1. Catalogue the API

Open **APIs as MCP** → **New**.

| Field | What to put |
|---|---|
| New id | `orders`. The MCP endpoint will be `http://<api-mcp>:8113/orders/mcp`. |
| Kind | `REST` |
| Base url | Where calls go, e.g. `https://orders.internal/v1`. Leave empty to use the first absolute server in the document. |
| Spec url | Where the OpenAPI document is, e.g. `https://orders.internal/v1/openapi.json`. |
| Spec file / Spec content | Alternatively, upload the document, or paste it as JSON or YAML. A pasted or uploaded document is used instead of the URL. |

Save.

## 2. Choose the operations

On the saved entry, open the menu (⋯) → **Import operations**. Baton reads the document and stores
every operation it declares, **unticked**. An imported API offers nothing until you choose.

Edit the entry. In **Tools**, open each operation you want to offer:

- tick **Exposed**;
- give it a clear **Tool name**, unique within the API, e.g. `get_order`;
- write the **Description** the model will read, saying what the operation does and when to use
  it. The spec's summary is only a starting point;
- optionally set **Required roles**. The caller's token must carry one of them to call the tool.

Then save the entry. Operations you leave unticked stay listed for later. Re-importing after the API
changes adds the new operations, unticked, and leaves your choices alone.

:::tip
Start with read-only operations. An agent that can only read cannot do damage by misunderstanding
a request. Add operations that change data once you have seen how the agent uses the read-only
ones, and put roles on them.
:::

## 3. Choose how Baton authenticates

In **Authentication**, pick the type the API needs, then type the secret in **New secret** and
save. The secret is encrypted; the other fields are plain configuration.

| The API wants | Choose | Also fill in |
|---|---|---|
| What its OpenAPI `securitySchemes` say | `From spec` (default) | |
| A fixed bearer token | `Bearer` | |
| An API key | `Api key` | Key name, and where it goes (header, query, cookie) |
| User and password | `Basic` | Username |
| OAuth2 machine-to-machine | `Oauth 2 client credentials` | Token URL, client id, scope |
| The end user's own identity | `Forward caller` | Nothing: the caller's token is passed on |
| Nothing | `None` | |

`Forward caller` is the right choice when the API trusts the same identity provider as Baton and
should apply each user's own permissions. Every field is described in
[APIs as MCP](/catalogues/apis-as-mcp/#authentication).

## 4. Check it is served

`baton-api-mcp` reads the catalogue every 30 seconds. Its log says
`API orders is served at /orders/mcp (and /orders/sse) with N tool(s)`. You can list the tools
with any MCP client, or with curl:

```bash
U=http://localhost:8113/orders/mcp
H=(-H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream')
SID=$(curl -s -D - "${H[@]}" $U -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}' \
  | grep -i mcp-session-id | awk '{print $2}' | tr -d '\r')
curl -s "${H[@]}" -H "Mcp-Session-Id: $SID" $U -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
curl -s "${H[@]}" -H "Mcp-Session-Id: $SID" $U -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
```

## 5. Give the tools to an agent

Catalogue the endpoint in **MCP servers**: URL `http://api-mcp:8113/orders/mcp`, transport
`STREAMABLE_HTTP`. Then tick it in the agent's **Tools and sources**. On the next prompt, the agent
can call the operations you exposed.

## As YAML

```yaml
kind: apimcp
id: orders
name: Orders API
apiKind: REST
specUrl: https://orders.internal/v1/openapi.json
auth:
  type: OAUTH2_CLIENT_CREDENTIALS
  tokenUrl: https://idp.internal/realms/acme/protocol/openid-connect/token
  clientId: baton
credentialEnv: ORDERS_CLIENT_SECRET
tools:
  - operation: GET /orders/{id}
    toolName: get_order
    description: Returns one order by its id, with its lines and status.
  - operation: POST /orders/{id}/cancel
    toolName: cancel_order
    description: Cancels an order that has not shipped yet. Confirm with the user first.
    requiredRoles: [support]
  - operation: DELETE /orders/{id}
    toolName: delete_order
    exposed: false
```

See [GitOps](/guides/gitops/#baton-gitops-apimcp-example).

## Troubleshooting

| Symptom | Cause |
|---|---|
| No endpoint is served | The entry is disabled, nothing is ticked, or the document could not be read. The `baton-api-mcp` log says which. |
| "it has no base url and its OpenAPI document declares no absolute server" | Set **Base url**. |
| A tool is missing | Its operation is no longer in the document, or it has required roles and `baton-api-mcp` cannot verify tokens (`BATON_OIDC_JWKS_URI`). |
| The tool answers "This API needs a credential and none is stored" | Type the secret in **New secret** and save. |
| HTTP 401 from the API | Wrong secret, or the wrong authentication type. With OAuth2, Baton fetches a new token once before giving up. |
