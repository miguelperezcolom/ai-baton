---
title: "Deploy on Kubernetes"
description: "Run Baton on a Kubernetes cluster, behind an existing Keycloak, with one script."
---

`deploy/kubernetes` runs the same services as the [Quickstart](/guides/quickstart/)'s compose stack
on a Kubernetes cluster: the control plane, the agent runtime, api-mcp, Claude Code, Postgres with
pgvector, a small embedding model for the RAG sources, and the proxy that is the one public address.
The identity provider is one you already run: the script creates Baton's realm in your Keycloak.

## What the cluster needs

- **ingress-nginx** and **cert-manager** with a `ClusterIssuer` called `letsencrypt`;
- a default storage class (Postgres and the Claude Code workspaces keep a volume each);
- a **Keycloak** the pods can reach, and its admin password;
- a DNS record for Baton's host pointing at the ingress controller, before the certificate is asked for.

## Run it

```bash
BATON_HOST=baton.example.com \
KEYCLOAK_URL=https://auth.example.com \
KEYCLOAK_INTERNAL_URL=http://keycloak.idp.svc:8080 \
KEYCLOAK_ADMIN_PASSWORD=… \
SEED_LLM_API_KEY=… \
./deploy/kubernetes/deploy.sh
```

It is idempotent: run it again after changing anything. On the first run it:

1. generates the service token, the encryption key, the database password and the client secrets,
   and keeps them in `deploy/kubernetes/.secrets/<namespace>.env` (git-ignored), so later runs reuse
   them;
2. creates the realm `baton` in Keycloak, with the console's client for `https://$BATON_HOST`, the
   roles, and a first user `admin` (password in the secrets file, to change at the first sign-in).
   An existing realm is left as it is;
3. creates the namespace `baton`, the `baton` Secret, and applies `baton.yaml`.

Then open `https://$BATON_HOST`. The first start seeds a model (Anthropic, with `SEED_LLM_API_KEY`,
or without a credential to fill in the console), Baton's documentation as a RAG source, and an
assistant using both.

| Variable | Default | |
|---|---|---|
| `NS`, `REALM` | `baton` | The namespace, and the realm in Keycloak. |
| `BATON_VERSION` | `main` | The image tag (`ghcr.io/miguelperezcolom/baton-*`). |
| `REGION` | `hel1` | Every pod is pinned to this `topology.kubernetes.io/region`, and to amd64. |
| `SEED_LLM_PROVIDER`, `SEED_LLM_MODEL` | `ANTHROPIC`, `claude-sonnet-5-5` | The first model. |
| `EMBEDDINGS_URL` | the in-namespace model | Any OpenAI-shaped `/v1/embeddings`. |
| `QUOTA_CPU`, `QUOTA_MEMORY` | `3`, `6Gi` | The namespace's ceiling on requests (a `ResourceQuota`). |
| `QUOTA_MEMORY_LIMIT`, `QUOTA_STORAGE` | `14Gi`, `50Gi` | Its ceiling on memory limits and on volumes. |
| `KUBECTL` | `kubectl` | e.g. `kubectl --context my-cluster`. |

## What is public

Only the proxy, through the ingress: the console, and the chat under `/ai`. `/a2a` and
`/internal`, which are service to service, answer 404 from outside, as in compose. Claude Code,
Postgres and the embedding model have no ingress.

Token exchange for MCP servers (RFC 8693) needs Keycloak 26.2 or later; on an older one, everything
else works.

## What it costs

On a cluster that adds machines on demand (Karpenter, CloudFleet…), what the pods *request* is what
turns into machines. The namespace has a `ResourceQuota`, so Baton can never reserve more than
`QUOTA_CPU` and `QUOTA_MEMORY`, whatever runs in it: a pod that would go over is refused, and the
cluster does not buy a machine for it. Idle, Baton requests about 1.1 CPU and 3.2 GiB, plus 30 GiB of
volumes. `kubectl -n baton describe resourcequota baton` shows what is used against the ceiling.
