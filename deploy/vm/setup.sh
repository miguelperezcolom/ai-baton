#!/usr/bin/env bash
# Baton on one Hetzner Cloud server, from your machine: creates (or finds) the server, its firewall
# and its DNS record, copies deploy/vm there with freshly generated secrets, and starts it.
# Run it again to update: it keeps the server, the secrets and the data, pulls the images and
# restarts what changed.
#
#   HCLOUD_TOKEN=…            a Hetzner Cloud API token (read & write) of the project to use
#   BATON_HOST=baton.example.com
#   NETLIFY_TOKEN=…           optional: creates/updates the A record in Netlify DNS; otherwise
#                             point BATON_HOST at the server's address yourself before the first run
#   NETLIFY_ZONE=example.com  the Netlify DNS zone BATON_HOST is in
#   SERVER_NAME=baton  SERVER_TYPE=cx33  LOCATION=nbg1 (fsn1, hel1 when nbg1 has none)  SSH_KEY=~/.ssh/id_ed25519.pub
#   BATON_ADMIN_USER=admin  BATON_ADMIN_EMAIL=
#
# Secrets are kept in deploy/vm/.secrets/<BATON_HOST>.env (git-ignored, mode 600).
set -euo pipefail
cd "$(dirname "$0")"

: "${HCLOUD_TOKEN:?set HCLOUD_TOKEN}"
: "${BATON_HOST:?set BATON_HOST}"
SERVER_NAME="${SERVER_NAME:-baton}"
SERVER_TYPE="${SERVER_TYPE:-cx33}"
LOCATION="${LOCATION:-nbg1}"
SSH_KEY="${SSH_KEY:-$HOME/.ssh/id_ed25519.pub}"
BATON_ADMIN_USER="${BATON_ADMIN_USER:-admin}"
BATON_ADMIN_EMAIL="${BATON_ADMIN_EMAIL:-}"
export HCLOUD_TOKEN

command -v hcloud >/dev/null || { echo "Install the Hetzner CLI first: brew install hcloud" >&2; exit 1; }

SECRETS=".secrets/$BATON_HOST.env"
mkdir -p .secrets && chmod 700 .secrets
if [ ! -f "$SECRETS" ]; then
  gen() { openssl rand -base64 32 | tr -d '/+=' | head -c 32; }
  umask 077
  {
    echo "BATON_SERVICE_TOKEN=$(gen)"
    echo "BATON_CRYPTO_KEY=$(openssl rand -base64 32)"
    echo "BATON_DB_PASSWORD=$(gen)"
    echo "BATON_AGENT_EXCHANGE_SECRET=$(gen)"
    echo "BATON_API_MCP_EXCHANGE_SECRET=$(gen)"
    echo "BATON_GITHUB_AUTOPILOT_SECRET=$(openssl rand -hex 32)"
    echo "KEYCLOAK_ADMIN_PASSWORD=$(gen)"
    echo "BATON_ADMIN_PASSWORD=$(gen | head -c 16)"
  } > "$SECRETS"
  echo "Generated $SECRETS"
fi
set -a; . "./$SECRETS"; set +a

echo "══ 1/4  Server $SERVER_NAME ══"
key_name="baton-$(whoami)"
if ! hcloud ssh-key describe "$key_name" >/dev/null 2>&1; then
  hcloud ssh-key create --name "$key_name" --public-key-from-file "$SSH_KEY" >/dev/null
fi
if ! hcloud firewall describe "$SERVER_NAME" >/dev/null 2>&1; then
  hcloud firewall create --name "$SERVER_NAME" >/dev/null
  for port in 22 80 443; do
    hcloud firewall add-rule "$SERVER_NAME" --direction in --protocol tcp --port "$port" \
      --source-ips 0.0.0.0/0 --source-ips ::/0 >/dev/null
  done
fi
if ! hcloud server describe "$SERVER_NAME" >/dev/null 2>&1; then
  cat > /tmp/baton-cloud-init.$$ <<'INIT'
#cloud-config
package_update: true
packages: [ca-certificates, curl, rsync, unattended-upgrades]
runcmd:
  - curl -fsSL https://get.docker.com | sh
  - systemctl enable --now docker
  - mkdir -p /opt/baton
INIT
  hcloud server create --name "$SERVER_NAME" --type "$SERVER_TYPE" --image ubuntu-24.04 \
    --location "$LOCATION" --ssh-key "$key_name" --firewall "$SERVER_NAME" \
    --user-data-from-file /tmp/baton-cloud-init.$$ >/dev/null
  rm -f /tmp/baton-cloud-init.$$
  echo "Created $SERVER_NAME ($SERVER_TYPE, $LOCATION)"
fi
IP=$(hcloud server ip "$SERVER_NAME")
echo "Address: $IP"

echo "══ 2/4  DNS $BATON_HOST ══"
if [ -n "${NETLIFY_TOKEN:-}" ]; then
  : "${NETLIFY_ZONE:?set NETLIFY_ZONE (the Netlify DNS zone of BATON_HOST)}"
  python3 - "$NETLIFY_TOKEN" "$NETLIFY_ZONE" "$BATON_HOST" "$IP" <<'PY'
import json, sys, urllib.request
token, zone_name, host, ip = sys.argv[1:]
def call(method, path, body=None):
    req = urllib.request.Request("https://api.netlify.com/api/v1" + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    with urllib.request.urlopen(req) as r:
        text = r.read()
        return json.loads(text) if text else None
zone = next(z for z in call("GET", "/dns_zones") if z["name"] == zone_name)
records = call("GET", f"/dns_zones/{zone['id']}/dns_records")
same = [r for r in records if r["hostname"] == host and r["type"] == "A"]
if any(r["value"] == ip for r in same):
    print(f"{host} already points at {ip}")
else:
    for r in same:
        call("DELETE", f"/dns_zones/{zone['id']}/dns_records/{r['id']}")
    call("POST", f"/dns_zones/{zone['id']}/dns_records", {"type": "A", "hostname": host, "value": ip, "ttl": 300})
    print(f"{host} → {ip}")
PY
else
  echo "No NETLIFY_TOKEN: make sure $BATON_HOST points at $IP."
fi

echo "══ 3/4  Files ══"
SSH="ssh -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile=$PWD/.secrets/known_hosts root@$IP"
for i in $(seq 1 60); do
  $SSH 'command -v docker >/dev/null && test -d /opt/baton' 2>/dev/null && break
  [ "$i" = 60 ] && { echo "The server did not finish its first boot (docker missing)." >&2; exit 1; }
  sleep 5
done
fill() {
  python3 -c '
import os, re, sys
names = sys.argv[1].split()
print(re.sub(r"\$\{(\w+)\}", lambda m: os.environ[m.group(1)] if m.group(1) in names else m.group(0), sys.stdin.read()), end="")
' "$1"
}
export BATON_HOST BATON_ADMIN_USER BATON_ADMIN_EMAIL
fill "BATON_HOST BATON_AGENT_EXCHANGE_SECRET BATON_API_MCP_EXCHANGE_SECRET BATON_ADMIN_USER BATON_ADMIN_EMAIL BATON_ADMIN_PASSWORD" \
  < ../kubernetes/realm-baton.json > ".secrets/$BATON_HOST.realm.json"
chmod 600 ".secrets/$BATON_HOST.realm.json"
rsync -az -e "${SSH% root@*}" compose.yaml Caddyfile postgres "root@$IP:/opt/baton/"
# /opt/baton is root's alone; the realm (client secrets, the first password) is readable inside it so
# that Keycloak, which does not run as root in its container, can import it.
$SSH 'chmod 700 /opt/baton; umask 022; cat > /opt/baton/realm-baton.json' < ".secrets/$BATON_HOST.realm.json"
{ cat "$SECRETS"; echo "BATON_HOST=$BATON_HOST"; echo "BATON_VERSION=${BATON_VERSION:-main}"; } \
  | $SSH 'umask 077; cat > /opt/baton/.env'

echo "══ 4/4  Baton ══"
$SSH 'cd /opt/baton && docker compose pull -q && docker compose up -d --remove-orphans'
echo "Waiting for https://$BATON_HOST …"
for i in $(seq 1 90); do
  curl -fsS -o /dev/null "https://$BATON_HOST/auth/realms/baton" 2>/dev/null && break
  [ "$i" = 90 ] && { echo "Not answering yet: ssh root@$IP 'cd /opt/baton && docker compose ps'" >&2; exit 1; }
  sleep 10
done
echo "Baton is up: https://$BATON_HOST"
echo "First sign-in: $BATON_ADMIN_USER, password BATON_ADMIN_PASSWORD in $SECRETS (you will be asked to change it)."
echo "GitHub autopilot webhooks: https://$BATON_HOST/webhooks/github/autopilot/<account>, secret BATON_GITHUB_AUTOPILOT_SECRET."
