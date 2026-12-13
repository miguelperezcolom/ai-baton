#!/usr/bin/env bash
# Deploys Baton to a Kubernetes cluster that already has ingress-nginx, cert-manager (a ClusterIssuer
# `letsencrypt`) and a Keycloak. Idempotent: re-run it after changing anything here.
#
#   BATON_HOST=baton.example.com KEYCLOAK_URL=https://auth.example.com \
#   KEYCLOAK_INTERNAL_URL=http://keycloak.idp.svc:8080 KEYCLOAK_ADMIN_PASSWORD=… \
#   ./deploy/kubernetes/deploy.sh
#
# Secrets are generated on the first run and kept in deploy/kubernetes/.secrets/<namespace>.env
# (git-ignored), so later runs keep the ones already in the cluster and in Keycloak.
# The DNS record for BATON_HOST must point at the ingress controller before the certificate is issued.
set -euo pipefail
cd "$(dirname "$0")"

: "${BATON_HOST:?the public host name, e.g. baton.example.com}"
: "${KEYCLOAK_URL:?Keycloak as the browser reaches it, e.g. https://auth.example.com}"
: "${KEYCLOAK_INTERNAL_URL:?Keycloak as the pods reach it, e.g. http://keycloak.idp.svc:8080}"
NS="${NS:-baton}"
REALM="${REALM:-baton}"
BATON_VERSION="${BATON_VERSION:-main}"
KUBECTL="${KUBECTL:-kubectl}"
SEED_LLM_PROVIDER="${SEED_LLM_PROVIDER:-ANTHROPIC}"
SEED_LLM_MODEL="${SEED_LLM_MODEL:-claude-sonnet-5-5}"
EMBEDDINGS_URL="${EMBEDDINGS_URL:-http://embeddings}"
REGION="${REGION:-hel1}"
# The namespace's ceiling (ResourceQuota): what it may reserve at most, so the bill has a top.
QUOTA_CPU="${QUOTA_CPU:-3}"
QUOTA_MEMORY="${QUOTA_MEMORY:-6Gi}"
QUOTA_MEMORY_LIMIT="${QUOTA_MEMORY_LIMIT:-14Gi}"
QUOTA_STORAGE="${QUOTA_STORAGE:-50Gi}"
BATON_ADMIN_USER="${BATON_ADMIN_USER:-admin}"
BATON_ADMIN_EMAIL="${BATON_ADMIN_EMAIL:-}"

SECRETS=".secrets/$NS.env"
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
    echo "BATON_ADMIN_PASSWORD=$(gen | head -c 16)"
  } > "$SECRETS"
  echo "Generated $SECRETS"
fi
# Added after the first release: generated into an existing secrets file too.
if ! grep -q '^BATON_GITHUB_AUTOPILOT_SECRET=' "$SECRETS"; then
  (umask 077; echo "BATON_GITHUB_AUTOPILOT_SECRET=$(openssl rand -hex 32)" >> "$SECRETS")
fi
set -a; . "./$SECRETS"; set +a

OIDC_ISSUER="$KEYCLOAK_URL/realms/$REALM"
OIDC_INTERNAL="$KEYCLOAK_INTERNAL_URL/realms/$REALM"
export QUOTA_CPU QUOTA_MEMORY QUOTA_MEMORY_LIMIT QUOTA_STORAGE REGION NS BATON_HOST BATON_VERSION OIDC_ISSUER OIDC_INTERNAL SEED_LLM_PROVIDER SEED_LLM_MODEL EMBEDDINGS_URL \
       BATON_ADMIN_USER BATON_ADMIN_EMAIL
export CADDYFILE_SHA
CADDYFILE_SHA=$(shasum baton.yaml | cut -c1-12)

# ${NAME} → its value, only for the names exported above (a literal $ elsewhere stays).
fill() {
  python3 -c '
import os, re, sys
names = sys.argv[1].split()
text = sys.stdin.read()
print(re.sub(r"\$\{(\w+)\}", lambda m: os.environ[m.group(1)] if m.group(1) in names else m.group(0), text), end="")
' "$1"
}

echo "══ 1/3  Keycloak realm $REALM ══"
[ -n "${KEYCLOAK_ADMIN_PASSWORD:-}" ] || { echo "Set KEYCLOAK_ADMIN_PASSWORD (Keycloak's admin)." >&2; exit 1; }
# The admin password goes in on stdin, so it never shows in the process list.
token=$(printf %s "$KEYCLOAK_ADMIN_PASSWORD" | curl -fsS -d grant_type=password -d client_id=admin-cli \
  -d username="${KEYCLOAK_ADMIN_USER:-admin}" --data-urlencode "password@-" \
  "$KEYCLOAK_URL/realms/master/protocol/openid-connect/token" | python3 -c 'import json,sys;print(json.load(sys.stdin)["access_token"])')
if curl -fsS -o /dev/null -H "Authorization: Bearer $token" "$KEYCLOAK_URL/admin/realms/$REALM" 2>/dev/null; then
  echo "Realm $REALM exists: left as it is (change it in Keycloak's console)."
else
  fill "BATON_HOST BATON_AGENT_EXCHANGE_SECRET BATON_API_MCP_EXCHANGE_SECRET BATON_ADMIN_USER BATON_ADMIN_EMAIL BATON_ADMIN_PASSWORD" \
    < realm-baton.json | sed "s/\"realm\": \"baton\"/\"realm\": \"$REALM\"/; s/default-roles-baton/default-roles-$REALM/" \
    | curl -fsS -H "Authorization: Bearer $token" -H 'Content-Type: application/json' --data-binary @- \
      "$KEYCLOAK_URL/admin/realms"
  echo "Realm $REALM created; first sign-in: $BATON_ADMIN_USER with the password in $SECRETS (you will be asked to change it)."
fi

echo "══ 2/3  Namespace and secrets ══"
$KUBECTL create namespace "$NS" --dry-run=client -o yaml | $KUBECTL apply -f -
$KUBECTL -n "$NS" create secret generic baton \
  --from-literal=BATON_SERVICE_TOKEN="$BATON_SERVICE_TOKEN" \
  --from-literal=BATON_CRYPTO_KEY="$BATON_CRYPTO_KEY" \
  --from-literal=BATON_DB_PASSWORD="$BATON_DB_PASSWORD" \
  --from-literal=BATON_AGENT_EXCHANGE_SECRET="$BATON_AGENT_EXCHANGE_SECRET" \
  --from-literal=BATON_GITHUB_AUTOPILOT_SECRET="$BATON_GITHUB_AUTOPILOT_SECRET" \
  --from-literal=BATON_SEED_RAG_URL="jdbc:postgresql://postgres:5432/baton?user=baton&password=$BATON_DB_PASSWORD" \
  ${SEED_LLM_API_KEY:+--from-literal=BATON_SEED_LLM_API_KEY="$SEED_LLM_API_KEY"} \
  --dry-run=client -o yaml | $KUBECTL apply -f -

echo "══ 3/3  Baton ══"
fill "QUOTA_CPU QUOTA_MEMORY QUOTA_MEMORY_LIMIT QUOTA_STORAGE REGION NS BATON_HOST BATON_VERSION OIDC_ISSUER OIDC_INTERNAL SEED_LLM_PROVIDER SEED_LLM_MODEL EMBEDDINGS_URL CADDYFILE_SHA" \
  < baton.yaml | $KUBECTL apply -f -
for d in embeddings control-plane agent api-mcp claude-code proxy; do
  $KUBECTL -n "$NS" rollout status "deployment/$d" --timeout=15m
done
echo
echo "Baton: https://$BATON_HOST   (sign in as $BATON_ADMIN_USER; password in deploy/kubernetes/$SECRETS)"
