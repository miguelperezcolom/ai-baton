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

The listing shows why a model can or cannot be served: `usable`, `disabled`,
`provider not supported` or `no credential`.

The credential cannot be read back. "Credential" shows `set` or `missing`. To change it, type the
key in "New api key" and use the "Replace credential" action; saving the form never touches the
stored key. To stop using a model, disable it.

A model cannot be deleted while an agent uses it or a RAG source embeds with it.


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
