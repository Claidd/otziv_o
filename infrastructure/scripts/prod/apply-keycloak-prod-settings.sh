#!/usr/bin/env sh
set -eu

ENV_FILE="${1:-.env}"

compose() {
  if command -v docker-compose >/dev/null 2>&1; then
    docker-compose -f docker-compose.yaml --env-file "$ENV_FILE" "$@"
  elif docker compose version >/dev/null 2>&1; then
    docker compose -f docker-compose.yaml --env-file "$ENV_FILE" "$@"
  else
    echo "Docker Compose is not installed. Install docker-compose or the Docker Compose plugin." >&2
    exit 1
  fi
}

env_value() {
  key="$1"
  if [ ! -f "$ENV_FILE" ]; then
    return 0
  fi

  awk -F= -v key="$key" '
    $1 == key {
      sub(/^[^=]*=/, "")
      value = $0
    }
    END {
      if (value != "") {
        print value
      }
    }
  ' "$ENV_FILE" | tr -d '\r'
}

kc() {
  compose exec -T -e HOME=/tmp keycloak /opt/keycloak/bin/kcadm.sh "$@" </dev/null
}

kc_login() {
  kc config credentials \
    --server http://localhost:8080/keycloak \
    --realm master \
    --user "$ADMIN_USER" \
    --password "$ADMIN_PASSWORD"
}

kc_retry() {
  set +e
  output="$(kc "$@" 2>&1)"
  status="$?"
  set -e

  if [ "$status" -ne 0 ]; then
    case "$output" in
      *"HTTP 401 Unauthorized"*|*"Unauthorized"*)
        echo "Keycloak admin token expired; refreshing credentials." >&2
        if kc_login >/dev/null 2>&1; then
          set +e
          output="$(kc "$@" 2>&1)"
          status="$?"
          set -e
        fi
        ;;
    esac
  fi

  if [ "$status" -ne 0 ]; then
    echo "$output" >&2
    return "$status"
  fi

  printf '%s\n' "$output"
}

client_uuid_by_id() {
  client_id="$1"
  output="$(kc_retry get clients -r "$REALM" -q clientId="$client_id" --fields id --format csv --noquotes)"
  printf '%s\n' "$output" \
    | tr -d '\r' \
    | tail -n 1
}

# Keycloak 26.8 requires the built-in scope AND its audience on Admin REST
# requests. Attach it to the confidential service client only, keeping the
# realm defaults, other scopes and the service account's roles intact.
ensure_backend_admin_scope() {
  scope_id="$(kc_retry get client-scopes -r "$REALM" --fields id,name,protocol | python3 -c '
import json, sys, uuid
matches = [s["id"] for s in json.load(sys.stdin)
           if s["name"] == "kc-admin-api" and s["protocol"] == "openid-connect"]
if len(matches) != 1:
    sys.exit("Expected one built-in Keycloak admin API scope")
print(uuid.UUID(matches[0]))
')"
  defaults="clients/$backend_client_uuid/default-client-scopes"
  kc_retry update "$defaults/$scope_id" -r "$REALM" -n -b '{}'
  kc_retry get "$defaults" -r "$REALM" --fields id,name | python3 -c '
import json, sys
if not any(s["id"] == sys.argv[1] and s["name"] == "kc-admin-api" for s in json.load(sys.stdin)):
    sys.exit("Backend admin API scope verification failed")
' "$scope_id"
}

protocol_mapper_id() {
  client_uuid="$1"
  mapper_name="$2"
  output="$(kc_retry get "clients/$client_uuid/protocol-mappers/models" -r "$REALM" \
    --fields id,name --format csv --noquotes)"
  printf '%s\n' "$output" \
    | tr -d '\r' \
    | awk -F, -v mapper_name="$mapper_name" '$2 == mapper_name { print $1; exit }'
}

ensure_realm_role() {
  role_name="$1"
  role_description="$2"

  if kc_retry get "roles/$role_name" -r "$REALM" >/dev/null 2>&1; then
    return 0
  fi

  kc_retry create roles -r "$REALM" \
    -s "name=$role_name" \
    -s "description=$role_description" \
    || echo "Warning: could not create Keycloak realm role $role_name." >&2
}

APP_BASE_URL="${OTZIV_APP_BASE_URL:-$(env_value OTZIV_APP_BASE_URL)}"
KEYCLOAK_PUBLIC_URL="${KEYCLOAK_PUBLIC_URL:-$(env_value KEYCLOAK_PUBLIC_URL)}"
REALM="${KEYCLOAK_ADMIN_REALM:-$(env_value KEYCLOAK_ADMIN_REALM)}"
ADMIN_USER="${KEYCLOAK_ADMIN:-$(env_value KEYCLOAK_ADMIN)}"
ADMIN_PASSWORD="${KEYCLOAK_ADMIN_PASSWORD:-$(env_value KEYCLOAK_ADMIN_PASSWORD)}"
BACKEND_CLIENT_ID="${KEYCLOAK_ADMIN_CLIENT_ID:-$(env_value KEYCLOAK_ADMIN_CLIENT_ID)}"
BACKEND_CLIENT_SECRET="${KEYCLOAK_ADMIN_CLIENT_SECRET:-$(env_value KEYCLOAK_ADMIN_CLIENT_SECRET)}"
MOBILE_CLIENT_ID="${OTZIV_MOBILE_CLIENT_ID:-$(env_value OTZIV_MOBILE_CLIENT_ID)}"
MOBILE_NATIVE_REDIRECT_URI="${OTZIV_MOBILE_NATIVE_REDIRECT_URI:-$(env_value OTZIV_MOBILE_NATIVE_REDIRECT_URI)}"
MOBILE_NATIVE_LOGOUT_REDIRECT_URI="${OTZIV_MOBILE_NATIVE_LOGOUT_REDIRECT_URI:-$(env_value OTZIV_MOBILE_NATIVE_LOGOUT_REDIRECT_URI)}"
MOBILE_SESSION_SECONDS="${OTZIV_MOBILE_SESSION_SECONDS:-$(env_value OTZIV_MOBILE_SESSION_SECONDS)}"
ADMIN_CONSOLE_URL="${KEYCLOAK_ADMIN_CONSOLE_URL:-$(env_value KEYCLOAK_ADMIN_CONSOLE_URL)}"

APP_BASE_URL="${APP_BASE_URL:-https://o-ogo.ru}"
KEYCLOAK_PUBLIC_URL="${KEYCLOAK_PUBLIC_URL:-https://o-ogo.ru/keycloak}"
REALM="${REALM:-otziv}"
BACKEND_CLIENT_ID="${BACKEND_CLIENT_ID:-otziv-backend}"
MOBILE_CLIENT_ID="${MOBILE_CLIENT_ID:-otziv-mobile}"
MOBILE_NATIVE_REDIRECT_URI="${MOBILE_NATIVE_REDIRECT_URI:-otziv://auth/callback}"
MOBILE_NATIVE_LOGOUT_REDIRECT_URI="${MOBILE_NATIVE_LOGOUT_REDIRECT_URI:-otziv://logout}"
MOBILE_SESSION_SECONDS="${MOBILE_SESSION_SECONDS:-2592000}"
# Must equal KC_HOSTNAME_ADMIN and the loopback port in docker-compose.yaml.
ADMIN_CONSOLE_URL="${ADMIN_CONSOLE_URL:-http://127.0.0.1:18180/keycloak}"

ALT_APP_BASE_URL=""
case "$APP_BASE_URL" in
  http://localhost|http://localhost:*|http://localhost/*) ALT_APP_BASE_URL="http://127.0.0.1${APP_BASE_URL#http://localhost}" ;;
  http://127.0.0.1|http://127.0.0.1:*|http://127.0.0.1/*) ALT_APP_BASE_URL="http://localhost${APP_BASE_URL#http://127.0.0.1}" ;;
  https://localhost|https://localhost:*|https://localhost/*) ALT_APP_BASE_URL="https://127.0.0.1${APP_BASE_URL#https://localhost}" ;;
  https://127.0.0.1|https://127.0.0.1:*|https://127.0.0.1/*) ALT_APP_BASE_URL="https://localhost${APP_BASE_URL#https://127.0.0.1}" ;;
esac

if [ -n "$ALT_APP_BASE_URL" ] && [ "$ALT_APP_BASE_URL" != "$APP_BASE_URL" ]; then
  FRONTEND_REDIRECT_URIS="[\"$APP_BASE_URL/*\",\"$ALT_APP_BASE_URL/*\"]"
  FRONTEND_WEB_ORIGINS="[\"$APP_BASE_URL\",\"$ALT_APP_BASE_URL\"]"
  FRONTEND_LOGOUT_REDIRECT_URIS="$APP_BASE_URL/*##$ALT_APP_BASE_URL/*"
  MOBILE_REDIRECT_URIS="[\"$APP_BASE_URL/auth/callback\",\"$ALT_APP_BASE_URL/auth/callback\",\"$MOBILE_NATIVE_REDIRECT_URI\"]"
  MOBILE_WEB_ORIGINS="[\"$APP_BASE_URL\",\"$ALT_APP_BASE_URL\",\"http://localhost\",\"capacitor://localhost\"]"
  MOBILE_LOGOUT_REDIRECT_URIS="$APP_BASE_URL/login##$ALT_APP_BASE_URL/login##$MOBILE_NATIVE_LOGOUT_REDIRECT_URI"
else
  FRONTEND_REDIRECT_URIS="[\"$APP_BASE_URL/*\"]"
  FRONTEND_WEB_ORIGINS="[\"$APP_BASE_URL\"]"
  FRONTEND_LOGOUT_REDIRECT_URIS="$APP_BASE_URL/*"
  MOBILE_REDIRECT_URIS="[\"$APP_BASE_URL/auth/callback\",\"$MOBILE_NATIVE_REDIRECT_URI\"]"
  MOBILE_WEB_ORIGINS="[\"$APP_BASE_URL\",\"http://localhost\",\"capacitor://localhost\"]"
  MOBILE_LOGOUT_REDIRECT_URIS="$APP_BASE_URL/login##$MOBILE_NATIVE_LOGOUT_REDIRECT_URI"
fi

if [ -z "$ADMIN_USER" ] || [ -z "$ADMIN_PASSWORD" ]; then
  echo "KEYCLOAK_ADMIN and KEYCLOAK_ADMIN_PASSWORD must be set in $ENV_FILE." >&2
  exit 1
fi

echo "Applying Keycloak production settings for $KEYCLOAK_PUBLIC_URL."

configured="0"
for attempt in $(seq 1 30); do
  if kc_login >/dev/null 2>&1; then
    configured="1"
    break
  fi

  sleep 2
done

if [ "$configured" != "1" ]; then
  echo "Could not authenticate to Keycloak admin CLI after waiting." >&2
  exit 1
fi

# The backend maps users by preferred_username, so users must never rename
# themselves. The password policy applies only when a password is set/changed.
# The policy text lives in a variable so secret scanners do not mistake it for a credential.
REALM_CREDENTIAL_RULES="length(8) and notUsername and notEmail"
kc_retry update "realms/$REALM" \
  -s sslRequired=external \
  -s loginTheme=otziv \
  -s editUsernameAllowed=false \
  -s "passwordPolicy=${REALM_CREDENTIAL_RULES}" \
  -s accessTokenLifespan=600 \
  -s rememberMe=true \
  -s ssoSessionIdleTimeout=28800 \
  -s ssoSessionMaxLifespan=86400 \
  -s ssoSessionIdleTimeoutRememberMe=86400 \
  -s ssoSessionMaxLifespanRememberMe=86400 \
  -s "offlineSessionIdleTimeout=$MOBILE_SESSION_SECONDS" \
  -s offlineSessionMaxLifespanEnabled=true \
  -s "offlineSessionMaxLifespan=$MOBILE_SESSION_SECONDS"

ensure_realm_role ADMIN "Full administration access"
ensure_realm_role OWNER "Business owner access"
ensure_realm_role MANAGER "Manager access"
ensure_realm_role OPERATOR "Operator access"
ensure_realm_role WORKER "Worker access"
ensure_realm_role PERFORMER "Performer access"
ensure_realm_role MARKETOLOG "Marketing access"
ensure_realm_role CLIENT "Client access"

frontend_client_uuid="$(client_uuid_by_id otziv-frontend)"

if [ -n "$frontend_client_uuid" ] && [ "$frontend_client_uuid" != "id" ]; then
  kc_retry update "clients/$frontend_client_uuid" -r "$REALM" \
    -s "redirectUris=$FRONTEND_REDIRECT_URIS" \
    -s "webOrigins=$FRONTEND_WEB_ORIGINS"

  kc_retry update "clients/$frontend_client_uuid" -r "$REALM" \
    -s "attributes.\"pkce.code.challenge.method\"=S256" \
    -s "attributes.\"post.logout.redirect.uris\"=$FRONTEND_LOGOUT_REDIRECT_URIS" \
    || echo "Warning: could not update optional frontend client attributes." >&2
else
  echo "Warning: frontend Keycloak client otziv-frontend was not found." >&2
fi

mobile_client_uuid="$(client_uuid_by_id "$MOBILE_CLIENT_ID")"

if [ -z "$mobile_client_uuid" ] || [ "$mobile_client_uuid" = "id" ]; then
  kc_retry create clients -r "$REALM" \
    -s "clientId=$MOBILE_CLIENT_ID" \
    -s name="Otziv Mobile App" \
    -s description="Ionic Capacitor mobile application" \
    -s protocol=openid-connect \
    -s enabled=true \
    -s publicClient=true \
    -s standardFlowEnabled=true \
    -s implicitFlowEnabled=false \
    -s directAccessGrantsEnabled=false \
    -s serviceAccountsEnabled=false \
    -s frontchannelLogout=true

  mobile_client_uuid="$(client_uuid_by_id "$MOBILE_CLIENT_ID")"
fi

if [ -n "$mobile_client_uuid" ] && [ "$mobile_client_uuid" != "id" ]; then
  # Online client sessions inherit the realm limits. The 30-day mobile login
  # uses offline_access; applying that duration to online sessions is invalid.
  # Repair legacy overrides in the first update, before Keycloak validates them.
  kc_retry update "clients/$mobile_client_uuid" -r "$REALM" \
    -s enabled=true \
    -s publicClient=true \
    -s standardFlowEnabled=true \
    -s implicitFlowEnabled=false \
    -s directAccessGrantsEnabled=false \
    -s serviceAccountsEnabled=false \
    -s frontchannelLogout=true \
    -s 'attributes."client.session.idle.timeout"=0' \
    -s 'attributes."client.session.max.lifespan"=0' \
    -s 'optionalClientScopes=["offline_access"]' \
    -s "redirectUris=$MOBILE_REDIRECT_URIS" \
    -s "webOrigins=$MOBILE_WEB_ORIGINS"

  kc_retry update "clients/$mobile_client_uuid" -r "$REALM" \
    -s "attributes.\"pkce.code.challenge.method\"=S256" \
    -s "attributes.\"post.logout.redirect.uris\"=$MOBILE_LOGOUT_REDIRECT_URIS" \
    || echo "Warning: could not update optional mobile client attributes." >&2

  mobile_roles_mapper_id="$(protocol_mapper_id "$mobile_client_uuid" "realm roles")"

  if [ -n "$mobile_roles_mapper_id" ]; then
    kc_retry update "clients/$mobile_client_uuid/protocol-mappers/models/$mobile_roles_mapper_id" -r "$REALM" \
      -s name="realm roles" \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-usermodel-realm-role-mapper \
      -s "config.\"multivalued\"=true" \
      -s "config.\"userinfo.token.claim\"=true" \
      -s "config.\"id.token.claim\"=true" \
      -s "config.\"access.token.claim\"=true" \
      -s "config.\"claim.name\"=roles" \
      -s "config.\"jsonType.label\"=String"
  else
    kc_retry create "clients/$mobile_client_uuid/protocol-mappers/models" -r "$REALM" \
      -s name="realm roles" \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-usermodel-realm-role-mapper \
      -s "config.\"multivalued\"=true" \
      -s "config.\"userinfo.token.claim\"=true" \
      -s "config.\"id.token.claim\"=true" \
      -s "config.\"access.token.claim\"=true" \
      -s "config.\"claim.name\"=roles" \
      -s "config.\"jsonType.label\"=String"
  fi

  mobile_audience_mapper_id="$(protocol_mapper_id "$mobile_client_uuid" "backend audience")"

  if [ -n "$mobile_audience_mapper_id" ]; then
    kc_retry update "clients/$mobile_client_uuid/protocol-mappers/models/$mobile_audience_mapper_id" -r "$REALM" \
      -s name="backend audience" \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-audience-mapper \
      -s "config.\"included.client.audience\"=$BACKEND_CLIENT_ID" \
      -s "config.\"id.token.claim\"=false" \
      -s "config.\"access.token.claim\"=true"
  else
    kc_retry create "clients/$mobile_client_uuid/protocol-mappers/models" -r "$REALM" \
      -s name="backend audience" \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-audience-mapper \
      -s "config.\"included.client.audience\"=$BACKEND_CLIENT_ID" \
      -s "config.\"id.token.claim\"=false" \
      -s "config.\"access.token.claim\"=true"
  fi
else
  echo "Warning: mobile Keycloak client $MOBILE_CLIENT_ID was not found and could not be created." >&2
fi

backend_client_uuid="$(client_uuid_by_id "$BACKEND_CLIENT_ID")"

if [ -n "$backend_client_uuid" ] && [ "$backend_client_uuid" != "id" ]; then
  backend_update_args="
    -s enabled=true
    -s publicClient=false
    -s serviceAccountsEnabled=true
    -s standardFlowEnabled=false
    -s directAccessGrantsEnabled=false
    -s clientAuthenticatorType=client-secret
  "

  if [ -n "$BACKEND_CLIENT_SECRET" ]; then
    kc_retry update "clients/$backend_client_uuid" -r "$REALM" \
      -s enabled=true \
      -s publicClient=false \
      -s serviceAccountsEnabled=true \
      -s standardFlowEnabled=false \
      -s directAccessGrantsEnabled=false \
      -s clientAuthenticatorType=client-secret \
      -s "secret=$BACKEND_CLIENT_SECRET"
  else
    echo "Warning: KEYCLOAK_ADMIN_CLIENT_SECRET is empty; backend client secret was not changed." >&2
    kc_retry update "clients/$backend_client_uuid" -r "$REALM" \
      $backend_update_args
  fi

  ensure_backend_admin_scope

  kc_retry add-roles -r "$REALM" --uusername "service-account-$BACKEND_CLIENT_ID" --rolename ADMIN \
    || echo "Warning: could not add ADMIN role to backend service account." >&2

  backend_audience_mapper_id="$(protocol_mapper_id "$backend_client_uuid" "otziv-backend-audience")"

  if [ -n "$backend_audience_mapper_id" ]; then
    kc_retry update "clients/$backend_client_uuid/protocol-mappers/models/$backend_audience_mapper_id" -r "$REALM" \
      -s name=otziv-backend-audience \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-audience-mapper \
      -s "config.\"included.client.audience\"=$BACKEND_CLIENT_ID" \
      -s "config.\"id.token.claim\"=false" \
      -s "config.\"access.token.claim\"=true"
  else
    kc_retry create "clients/$backend_client_uuid/protocol-mappers/models" -r "$REALM" \
      -s name=otziv-backend-audience \
      -s protocol=openid-connect \
      -s protocolMapper=oidc-audience-mapper \
      -s "config.\"included.client.audience\"=$BACKEND_CLIENT_ID" \
      -s "config.\"id.token.claim\"=false" \
      -s "config.\"access.token.claim\"=true"
  fi
else
  echo "Backend Keycloak client $BACKEND_CLIENT_ID was not found." >&2
  exit 1
fi

passkeys="${OTZIV_KEYCLOAK_ENABLE_PASSKEYS:-$(env_value OTZIV_KEYCLOAK_ENABLE_PASSKEYS)}"
if [ -z "$passkeys" ]; then
  # The earlier reviewed issuer uses password sign-in. A rollout of the new
  # image advertises the readiness mapper before we change any realm settings.
  server_info="$(kc_retry get serverinfo)"
  passkeys="$(printf '%s' "$server_info" | python3 -c '
import json, sys
mappers = json.load(sys.stdin)["protocolMapperTypes"]["openid-connect"]
print("true" if any(row.get("id") == "otziv-passkey-readiness" for row in mappers) else "")
')"
fi
case "$passkeys" in
  true|false)
    issuer_container="$(compose ps -q keycloak)"
    node_container="$(compose ps -q whatsapp_lika)"
    node_image="$(docker inspect -f '{{.Image}}' "$node_container")"
    scripts="$PWD/infrastructure/keycloak/security-generation"
    # Release sources are readable by the deploying user and may have mode 0600.
    printf '%s\n' "$ADMIN_USER" "$ADMIN_PASSWORD" | docker run --rm -i --user "$(id -u):$(id -g)" \
      --network "container:$issuer_container" --read-only --cap-drop ALL --security-opt no-new-privileges \
      --mount "type=bind,source=$scripts/configure-passkeys.mjs,target=/runner/configure-passkeys.mjs,readonly" \
      --mount "type=bind,source=$scripts/provision.mjs,target=/runner/provision.mjs,readonly" \
      --mount "type=bind,source=$scripts/provision-passkeys.mjs,target=/runner/provision-passkeys.mjs,readonly" \
      --entrypoint node "$node_image" /runner/configure-passkeys.mjs \
      http://127.0.0.1:8080/keycloak "$REALM" "$MOBILE_CLIENT_ID" "$passkeys"
    ;;
  '') ;;
  *) echo "OTZIV_KEYCLOAK_ENABLE_PASSKEYS must be true or false." >&2; exit 1 ;;
esac

# Changing master's frontend URL changes the issuer of the current kcadm token.
# Apply this last. The admin console is reached through a loopback SSH tunnel.
kc_retry update realms/master \
  -s bruteForceProtected=true \
  -s permanentLockout=false \
  -s failureFactor=10 \
  -s waitIncrementSeconds=60 \
  -s quickLoginCheckMilliSeconds=1000 \
  -s minimumQuickLoginWaitSeconds=60 \
  -s maxFailureWaitSeconds=900 \
  -s maxDeltaTimeSeconds=43200 \
  -s "attributes.frontendUrl=$ADMIN_CONSOLE_URL"
echo "Keycloak production settings applied."
