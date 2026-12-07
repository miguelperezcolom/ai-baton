---
title: "Models"
description: "LLM and embedding models: providers, options and credentials."
---

## Models (LLMs) catalogue

A model an agent can chat with, or that a RAG source embeds with.

| Field | Meaning |
|---|---|
| `provider` | `ANTHROPIC`, `OPENAI`, `OPENAI_COMPATIBLE`, `BEDROCK` or `VERTEX`. Only the first three can be used; `BEDROCK` and `VERTEX` can be catalogued but are reported as "provider not supported". |
| `model` | The provider's model id, verbatim (for example `claude-sonnet-5-5`, `qwen2.5:3b`). Not validated. |
| `baseUrl` | Required for `OPENAI_COMPATIBLE` (Ollama, vLLM, a gateway); empty for a provider's own endpoint. With or without a trailing `/v1`. |
| `temperature` | Between 0 and 1. |
| `maxTokens` | At least 256. |
| credential | The API key. Write-only (see below). In YAML, `credentialEnv` names an environment variable instead. |
| credential type | `API_KEY` (the default) or `WORKLOAD_IDENTITY`, Anthropic only: no key, see [Anthropic workload identity](#anthropic-workload-identity). |

The listing shows why a model can or cannot be served: `usable`, `disabled`,
`provider not supported`, `no credential`, `workload identity is Anthropic only` or
`workload identity incomplete`.

The credential cannot be read back. "Credential" shows `set` or `missing`. To change it, type the
key in "New api key" and use the "Replace credential" action; saving the form never touches the
stored key. To stop using a model, disable it.

A model cannot be deleted while an agent uses it or a RAG source embeds with it.


## Anthropic workload identity

An Anthropic model can be paid for without an API key. The agent shows Anthropic a token that its
platform already gives it, for example a Kubernetes service account token, and Anthropic exchanges
it for a short-lived access token under a federation rule. Nothing secret is stored in Baton, and
there is no key to rotate.

**On Anthropic's side** (once, by an organization admin): register your platform's token issuer
(for Kubernetes, the cluster's OIDC issuer) and create a federation rule that accepts the agent's
tokens and grants a service account. See Anthropic's documentation on workload identity federation.

**In the catalogue**, set the credential type to `WORKLOAD_IDENTITY` and fill in:

| Field | Meaning |
|---|---|
| `organizationId` | The Anthropic organization (a UUID). Required. |
| `federationRuleId` | The rule that accepts the agent's tokens (`fdrl_...`). Required. |
| `serviceAccountId` | Optional. The rule decides the service account; if set, it must be that one (`svac_...`). |
| `workspaceId` | Required when the rule covers more than one workspace; optional otherwise. |
| `identityTokenFile` | Where the agent reads its token. Default: `/var/run/secrets/anthropic/token`. |

**On the agent**, mount the token at that path. In Kubernetes, a projected service account token,
with the audience your federation rule expects:

```yaml
# in the baton-agent pod spec
volumes:
  - name: anthropic-token
    projected:
      sources:
        - serviceAccountToken:
            path: token
            audience: <the audience your federation rule expects>
            expirationSeconds: 3600
containers:
  - name: baton-agent
    volumeMounts:
      - name: anthropic-token
        mountPath: /var/run/secrets/anthropic
        readOnly: true
```

The agent reads the file for every exchange, so the kubelet can rotate the token in place. The
access token it gets is cached and refreshed before it expires. Each catalogue entry has its own
rule, so one agent can use several organizations or workspaces.

What to know:

- The token exchange and the model calls go to the entry's `baseUrl`, or to Anthropic's API when it
  is empty.
- If the token file cannot be read, the agent answers with an error that names the file.
- Workflow agents (run by EventConductor) need an API key. An entry with workload identity is
  refused there.
- The entry's stored API key is kept while it uses workload identity, so switching back to
  `API_KEY` restores it.

## How Baton stores credentials

Model API keys, API secrets and RAG connection URLs are encrypted with AES-256-GCM under
`BATON_CRYPTO_KEY` (32 bytes, base64; generate one with `openssl rand -base64 32`). The key exists
only in the control plane's environment.

- Without `BATON_CRYPTO_KEY` the console works, but credentials cannot be stored or read and the
  first-start seed does not run.
- There is no re-wrapping. Changing `BATON_CRYPTO_KEY` makes every stored credential unreadable:
  rotating it means entering the keys again.
- The encryption protects database dumps, backups and table reads. Anyone with both the database
  and the key can decrypt.

The only places that decrypt are the `/internal/**` endpoints that hand a running service what it
needs, which are protected by the service token (see [Security](/guides/security/)).
