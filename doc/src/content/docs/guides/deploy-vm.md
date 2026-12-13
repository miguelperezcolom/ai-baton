---
title: "Deploy on one server"
description: "Baton on a single Hetzner Cloud server with Docker Compose, its own Keycloak and HTTPS: independent of any cluster it looks after."
---

`deploy/vm` runs Baton on one server, on its own: PostgreSQL, its own Keycloak, the control plane,
the agent runtime (the console's chat), `baton-claude-code` and Caddy, which gets the HTTPS
certificate from Let's Encrypt. Nothing in it depends on a Kubernetes cluster, which makes it the
place for agents that look after one: when the cluster is down, Baton, its sign-in and its agents
are still up.

It leaves out what a small server does not need: Ollama and the documentation's RAG source (seeding
is off), `baton-api-mcp` and EventConductor. Add them from `deploy/compose` when you need them.

## Run it

From your machine, with the [Hetzner CLI](https://github.com/hetznercloud/cli) (`brew install hcloud`):

```bash
cd deploy/vm
HCLOUD_TOKEN=… BATON_HOST=baton.example.com BATON_ADMIN_USER=you ./setup.sh
```

- `HCLOUD_TOKEN`: an API token (read & write) of the Hetzner project the server goes in. Use a
  project of its own: a token reaches everything in its project.
- `BATON_HOST`: the server's name. With `NETLIFY_TOKEN` and `NETLIFY_ZONE` the script creates the
  `A` record in Netlify DNS; otherwise point the name at the address it prints.
- `SERVER_TYPE` (default `cx33`: 4 vCPU, 8 GB), `LOCATION` (default `nbg1`; try `fsn1` or `hel1`
  when Hetzner answers `resource_unavailable`), `SSH_KEY` (default `~/.ssh/id_ed25519.pub`).

The script creates the server (Ubuntu 24.04, Docker installed on first boot), a firewall that lets
in only SSH, HTTP and HTTPS, and the DNS record; generates the secrets into
`deploy/vm/.secrets/<host>.env` (git-ignored, mode 600); copies `compose.yaml`, the `Caddyfile` and
the realm; and starts everything. Run it again to update: it keeps the server, the secrets and the
data, pulls the images and recreates what changed.

The first sign-in is `BATON_ADMIN_USER` with the password `BATON_ADMIN_PASSWORD` from the secrets
file; Keycloak asks you to change it.

## On the server

- Everything is in `/opt/baton` (root only): `docker compose ps`, `docker compose logs -f control-plane`.
- Containers restart on their own, also after a reboot.
- Keycloak's admin console is never served publicly. Open it through a tunnel:
  `ssh -L 8180:127.0.0.1:8180 root@<server>`, then `http://localhost:8180/auth/admin/`, user `admin`
  and `KEYCLOAK_ADMIN_PASSWORD` from the secrets file.
- `compose.override.yaml` and `gitops/` are yours: `setup.sh` never overwrites them. Put catalogue
  entries as YAML in `gitops/` and turn on the directory source in the override, as in
  [GitOps](/guides/gitops/), to keep, for instance, a Claude Code account with its
  [GitHub autopilot](/guides/github-autopilot/) there.
- The GitHub autopilot's webhook is `https://<host>/webhooks/github/autopilot/<account>`, with
  `BATON_GITHUB_AUTOPILOT_SECRET` from the secrets file.

## Backups

The data is in Docker volumes: `baton_postgres` (catalogues, encrypted secrets, Keycloak) and
`baton_workspaces` (Claude Code's workspaces and tasks). Hetzner's server backups (+20 % of the
server's price) cover both; or dump PostgreSQL from cron:
`docker compose exec -T postgres pg_dumpall -U baton | gzip > /root/baton-$(date +%F).sql.gz`.
