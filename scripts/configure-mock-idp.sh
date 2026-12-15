#!/usr/bin/env bash
# Configure a mock upstream identity provider for local and CI e2e tests (RAID-1123).
#
# Creates:
#   1. a "mock-idp" realm in the same Keycloak, with one test user and one client
#      (this plays the part of ORCID), and
#   2. a test-only "mock-orcid" identity provider in the "raid" realm that points
#      at the mock realm, with the same first broker login flow and attribute
#      mappers as the real ORCID provider (see iam/doc/orcid-identity-provider.md).
#
# This lets an e2e test complete a brokered sign-in without any real third-party
# account. It is idempotent, so it is safe to re-run.
#
# NEVER run this against demo or prod. It creates a user with a known password.
# The script refuses to run unless KC_URL is local, or ALLOW_MOCK_IDP=true is set
# (for example for a disposable CI Keycloak on a non-local hostname).
#
# Usage:
#   KC_URL=http://localhost:8001 KC_ADMIN=admin KC_ADMIN_PASSWORD=admin \
#   ./scripts/configure-mock-idp.sh
#
# Requires: curl, and one of jq, python3 or python.
set -euo pipefail

KC_URL="${KC_URL:-http://localhost:8001}"
KC_REALM="${KC_REALM:-raid}"
# Where the raid realm's Keycloak reaches the mock realm for server-to-server calls
# (token, userinfo, certs). The browser still uses KC_URL. Keycloak in the local
# Docker stack listens on 8080 inside its container (mapped to 8001 on the host),
# so "localhost:8001" does not work from inside it. Override this if your Keycloak
# is not the local Docker one.
KC_ADMIN="${KC_ADMIN:-admin}"
KC_ADMIN_PASSWORD="${KC_ADMIN_PASSWORD:-admin}"

MOCK_REALM="${MOCK_REALM:-mock-idp}"
IDP_ALIAS="${IDP_ALIAS:-mock-orcid}"
IDP_DISPLAY_NAME="${IDP_DISPLAY_NAME:-Mock ORCID (test only)}"
# The client the raid realm uses to call the mock realm. Test-only values.
MOCK_CLIENT_ID="${MOCK_CLIENT_ID:-raid-broker}"
MOCK_CLIENT_SECRET="${MOCK_CLIENT_SECRET:-mock-idp-test-secret}"
# The test user who signs in on the mock provider. Test-only values.
MOCK_USER="${MOCK_USER:-mock-orcid-user}"
MOCK_PASSWORD="${MOCK_PASSWORD:-mock-orcid-password}"
MOCK_FIRST_NAME="${MOCK_FIRST_NAME:-Mock}"
MOCK_LAST_NAME="${MOCK_LAST_NAME:-Researcher}"

# --- Safety guard -----------------------------------------------------------
case "${KC_URL}" in
  http://localhost:*|http://localhost|http://127.0.0.1:*|http://127.0.0.1) ;;
  *)
    if [ "${ALLOW_MOCK_IDP:-}" != "true" ]; then
      echo "Refusing to create a mock identity provider on non-local Keycloak: ${KC_URL}" >&2
      echo "This creates a user with a known password. Set ALLOW_MOCK_IDP=true only for a" >&2
      echo "disposable test Keycloak, never demo or prod." >&2
      exit 1
    fi
    ;;
esac

case "${KC_URL}" in
  http://localhost:*|http://localhost|http://127.0.0.1:*|http://127.0.0.1)
    KC_INTERNAL_URL="${KC_INTERNAL_URL:-http://localhost:8080}" ;;
  *)
    KC_INTERNAL_URL="${KC_INTERNAL_URL:-${KC_URL}}" ;;
esac

# --- JSON helpers (jq, python3 or python) ------------------------------------
if command -v jq >/dev/null 2>&1; then
  # tr strips the carriage returns jq prints on Windows.
  json_get() { jq -r "($1) // empty" | tr -d '\r'; }
  json_ids() { jq -r '.[].id' | tr -d '\r'; }
else
  PY="$(command -v python3 || command -v python || true)"
  # python3 may be a non-working Microsoft Store stub on Windows.
  if [ -z "$PY" ] || ! "$PY" -c "pass" >/dev/null 2>&1; then
    PY="$(command -v python || true)"
  fi
  if [ -z "$PY" ] || ! "$PY" -c "pass" >/dev/null 2>&1; then
    echo "Need jq, python3 or python to parse JSON." >&2
    exit 1
  fi
  # Supports the simple paths used below: .a.b, .[0].id
  json_get() {
    "$PY" -c "
import sys, json, re
d = json.load(sys.stdin)
for part in re.findall(r'\[(\d+)\]|\.?([A-Za-z_][A-Za-z0-9_]*)', sys.argv[1]):
    idx, key = part
    try:
        d = d[int(idx)] if idx != '' else d[key]
    except (KeyError, IndexError, TypeError):
        d = ''
        break
print(d if d is not None else '')
" "$1"
  }
  json_ids() { "$PY" -c "import sys, json; [print(m['id']) for m in json.load(sys.stdin)]"; }
fi

echo "==> Authenticating to ${KC_URL} as ${KC_ADMIN}"
TOKEN=$(curl -sf -X POST "${KC_URL}/realms/master/protocol/openid-connect/token" \
  -d "client_id=admin-cli" -d "username=${KC_ADMIN}" \
  -d "password=${KC_ADMIN_PASSWORD}" -d "grant_type=password" | json_get '.access_token')

# api REALM METHOD PATH [BODY] - returns the response body, fails on HTTP errors.
api() {
  local realm="$1" method="$2" path="$3" body="${4:-}"
  if [ -n "$body" ]; then
    curl -sf -X "$method" "${KC_URL}/admin/realms/${realm}${path}" \
      -H "Authorization: Bearer ${TOKEN}" -H "Content-Type: application/json" -d "$body"
  else
    curl -sf -X "$method" "${KC_URL}/admin/realms/${realm}${path}" \
      -H "Authorization: Bearer ${TOKEN}"
  fi
}

# --- 1. Mock realm -----------------------------------------------------------
echo "==> Mock realm '${MOCK_REALM}'"
if curl -sf -H "Authorization: Bearer ${TOKEN}" "${KC_URL}/admin/realms/${MOCK_REALM}" >/dev/null 2>&1; then
  echo "    exists"
else
  echo "    creating"
  curl -sf -X POST "${KC_URL}/admin/realms" \
    -H "Authorization: Bearer ${TOKEN}" -H "Content-Type: application/json" \
    -d "{\"realm\":\"${MOCK_REALM}\",\"enabled\":true,\"sslRequired\":\"none\",\"registrationAllowed\":false}" >/dev/null
fi

# Pin the mock realm's issuer to the browser address. Without this, tokens issued
# via KC_URL are rejected at the userinfo endpoint when it is called via
# KC_INTERNAL_URL ("Invalid token issuer").
curl -sf -X PUT "${KC_URL}/admin/realms/${MOCK_REALM}" \
  -H "Authorization: Bearer ${TOKEN}" -H "Content-Type: application/json" \
  -d "{\"realm\":\"${MOCK_REALM}\",\"attributes\":{\"frontendUrl\":\"${KC_URL}\"}}" >/dev/null

# --- 2. Mock client (the 'raid' realm signs in to the mock realm with this) --
echo "==> Mock client '${MOCK_CLIENT_ID}'"
BROKER_REDIRECT="${KC_URL}/realms/${KC_REALM}/broker/${IDP_ALIAS}/endpoint"
CLIENT_BODY=$(cat <<JSON
{
  "clientId": "${MOCK_CLIENT_ID}",
  "enabled": true,
  "protocol": "openid-connect",
  "publicClient": false,
  "clientAuthenticatorType": "client-secret",
  "secret": "${MOCK_CLIENT_SECRET}",
  "standardFlowEnabled": true,
  "directAccessGrantsEnabled": false,
  "serviceAccountsEnabled": false,
  "redirectUris": ["${BROKER_REDIRECT}"]
}
JSON
)
CLIENT_UUID=$(api "${MOCK_REALM}" GET "/clients?clientId=${MOCK_CLIENT_ID}" | json_get '.[0].id')
if [ -n "${CLIENT_UUID}" ]; then
  echo "    exists - updating"
  api "${MOCK_REALM}" PUT "/clients/${CLIENT_UUID}" "${CLIENT_BODY}" >/dev/null
else
  echo "    creating"
  api "${MOCK_REALM}" POST "/clients" "${CLIENT_BODY}" >/dev/null
fi

# --- 3. Mock user ------------------------------------------------------------
echo "==> Mock user '${MOCK_USER}'"
USER_BODY=$(cat <<JSON
{
  "username": "${MOCK_USER}",
  "enabled": true,
  "emailVerified": true,
  "firstName": "${MOCK_FIRST_NAME}",
  "lastName": "${MOCK_LAST_NAME}",
  "email": "${MOCK_USER}@example.invalid"
}
JSON
)
USER_ID=$(api "${MOCK_REALM}" GET "/users?username=${MOCK_USER}&exact=true" | json_get '.[0].id')
if [ -n "${USER_ID}" ]; then
  echo "    exists - updating"
  api "${MOCK_REALM}" PUT "/users/${USER_ID}" "${USER_BODY}" >/dev/null
else
  echo "    creating"
  api "${MOCK_REALM}" POST "/users" "${USER_BODY}" >/dev/null
  USER_ID=$(api "${MOCK_REALM}" GET "/users?username=${MOCK_USER}&exact=true" | json_get '.[0].id')
fi
api "${MOCK_REALM}" PUT "/users/${USER_ID}/reset-password" \
  "{\"type\":\"password\",\"value\":\"${MOCK_PASSWORD}\",\"temporary\":false}" >/dev/null

# --- 4. Test identity provider in the raid realm -----------------------------
echo "==> Creating/updating '${IDP_ALIAS}' identity provider in realm '${KC_REALM}'"
echo "    browser URL ${KC_URL}, server-to-server URL ${KC_INTERNAL_URL}"
MOCK_OIDC="${KC_URL}/realms/${MOCK_REALM}/protocol/openid-connect"
MOCK_OIDC_INTERNAL="${KC_INTERNAL_URL}/realms/${MOCK_REALM}/protocol/openid-connect"
IDP_BODY=$(cat <<JSON
{
  "alias": "${IDP_ALIAS}",
  "displayName": "${IDP_DISPLAY_NAME}",
  "providerId": "oidc",
  "enabled": true,
  "trustEmail": false,
  "storeToken": false,
  "addReadTokenRoleOnCreate": false,
  "linkOnly": false,
  "firstBrokerLoginFlowAlias": "first broker login",
  "config": {
    "authorizationUrl": "${MOCK_OIDC}/auth",
    "tokenUrl": "${MOCK_OIDC_INTERNAL}/token",
    "userInfoUrl": "${MOCK_OIDC_INTERNAL}/userinfo",
    "jwksUrl": "${MOCK_OIDC_INTERNAL}/certs",
    "useJwksUrl": "true",
    "validateSignature": "true",
    "clientId": "${MOCK_CLIENT_ID}",
    "clientSecret": "${MOCK_CLIENT_SECRET}",
    "clientAuthMethod": "client_secret_post",
    "defaultScope": "openid profile",
    "disableUserInfo": "false",
    "syncMode": "FORCE",
    "pkceEnabled": "false"
  }
}
JSON
)
if api "${KC_REALM}" GET "/identity-provider/instances/${IDP_ALIAS}" >/dev/null 2>&1; then
  echo "    exists - updating"
  api "${KC_REALM}" PUT "/identity-provider/instances/${IDP_ALIAS}" "${IDP_BODY}" >/dev/null
else
  echo "    creating"
  api "${KC_REALM}" POST "/identity-provider/instances" "${IDP_BODY}" >/dev/null
fi

# Remove existing mappers so the script is idempotent.
echo "==> Clearing existing mappers on '${IDP_ALIAS}'"
api "${KC_REALM}" GET "/identity-provider/instances/${IDP_ALIAS}/mappers" \
  | json_ids \
  | while read -r id; do
      [ -n "$id" ] && api "${KC_REALM}" DELETE "/identity-provider/instances/${IDP_ALIAS}/mappers/${id}" >/dev/null
    done

# Same mappers as the real ORCID provider (iam/doc/orcid-identity-provider.md).
add_attr_mapper() { # name claim user-attribute
  local name="$1" claim="$2" attr="$3"
  echo "    + ${name}: claim '${claim}' -> ${attr}"
  api "${KC_REALM}" POST "/identity-provider/instances/${IDP_ALIAS}/mappers" "$(cat <<JSON
{
  "name": "${name}",
  "identityProviderAlias": "${IDP_ALIAS}",
  "identityProviderMapper": "oidc-user-attribute-idp-mapper",
  "config": {
    "syncMode": "FORCE",
    "claim": "${claim}",
    "user.attribute": "${attr}"
  }
}
JSON
)" >/dev/null
}

echo "==> Adding attribute mappers"
add_attr_mapper "orcid-given-name"  "given_name"  "firstName"
add_attr_mapper "orcid-family-name" "family_name" "lastName"
add_attr_mapper "orcid-id"          "sub"         "orcid"

echo
echo "==> Done. Test-only sign-in on the '${IDP_ALIAS}' button:"
echo "    username: ${MOCK_USER}"
echo "    password: ${MOCK_PASSWORD}"
