#!/usr/bin/env bash
# Общая идемпотентная настройка клиента; вызывающий скрипт предоставляет log.

read_json_field() {
  local field="$1"
  ruby -rjson -e "data = JSON.parse(STDIN.read); value = data$field; print(value.nil? ? '' : value)"
}

bootstrap_projects_lookup_client() {
  local base_url="${1:?Pass the Keycloak base URL}"
  base_url="${base_url%/}"
  local admin_user admin_password lookup_realm lookup_client_id lookup_client_secret admin_token client_uuid
  local service_account_user_id realm_management_client_id role_payload client_payload

  admin_user="${KEYCLOAK_ADMIN:-admin}"
  admin_password="${KEYCLOAK_ADMIN_PASSWORD:-admin}"
  lookup_realm="${PROJECTS_IDENTITY_KEYCLOAK_REALM:-dsbuilder}"
  lookup_client_id="${PROJECTS_IDENTITY_KEYCLOAK_CLIENT_ID:-projects-service}"
  lookup_client_secret="${PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET:-projects-service-secret}"

  log "Bootstrapping Keycloak client for Projects Service user lookup"

  admin_token="$(
    curl -fsS -X POST "$base_url/realms/master/protocol/openid-connect/token" \
      -H "Content-Type: application/x-www-form-urlencoded" \
      -d "client_id=admin-cli" \
      -d "grant_type=password" \
      --data-urlencode "username=$admin_user" \
      --data-urlencode "password=$admin_password" | read_json_field '["access_token"]'
  )"

  if [[ -z "$admin_token" ]]; then
    echo "[identity-gateway] Failed to obtain Keycloak admin token for bootstrap" >&2
    return 1
  fi

  client_uuid="$(
    curl -fsS -H "Authorization: Bearer $admin_token" \
      "$base_url/admin/realms/$lookup_realm/clients?clientId=$lookup_client_id" | \
      ruby -rjson -e 'data = JSON.parse(STDIN.read); print(data.first && data.first["id"] || "")'
  )"

  client_payload="$(LOOKUP_CLIENT_ID="$lookup_client_id" LOOKUP_CLIENT_SECRET="$lookup_client_secret" ruby -rjson -e '
    print JSON.generate({clientId: ENV.fetch("LOOKUP_CLIENT_ID"), name: "Projects Service Lookup",
      enabled: true, protocol: "openid-connect", publicClient: false, clientAuthenticatorType: "client-secret",
      secret: ENV.fetch("LOOKUP_CLIENT_SECRET"), standardFlowEnabled: false, directAccessGrantsEnabled: false,
      serviceAccountsEnabled: true})
  ')"
  if [[ -z "$client_uuid" ]]; then
    curl -fsS -X POST "$base_url/admin/realms/$lookup_realm/clients" \
      -H "Authorization: Bearer $admin_token" -H "Content-Type: application/json" \
      -d "$client_payload" >/dev/null
    client_uuid="$(
      curl -fsS -H "Authorization: Bearer $admin_token" \
        "$base_url/admin/realms/$lookup_realm/clients?clientId=$lookup_client_id" | \
        ruby -rjson -e 'data = JSON.parse(STDIN.read); print(data.first && data.first["id"] || "")'
    )"
  else
    curl -fsS -X PUT "$base_url/admin/realms/$lookup_realm/clients/$client_uuid" \
      -H "Authorization: Bearer $admin_token" -H "Content-Type: application/json" \
      -d "$client_payload" >/dev/null
  fi
  [[ -n "$client_uuid" ]] || { echo "Keycloak lookup client was not created" >&2; return 1; }

  service_account_user_id="$(
    curl -fsS -H "Authorization: Bearer $admin_token" \
      "$base_url/admin/realms/$lookup_realm/clients/$client_uuid/service-account-user" | \
      read_json_field '["id"]'
  )"

  realm_management_client_id="$(
    curl -fsS -H "Authorization: Bearer $admin_token" \
      "$base_url/admin/realms/$lookup_realm/clients?clientId=realm-management" | \
      ruby -rjson -e 'data = JSON.parse(STDIN.read); print(data.first && data.first["id"] || "")'
  )"

  role_payload="$(
    curl -fsS -H "Authorization: Bearer $admin_token" \
      "$base_url/admin/realms/$lookup_realm/clients/$realm_management_client_id/roles" | \
      ruby -rjson -e '
        data = JSON.parse(STDIN.read)
        selected = data.select { |role| ["query-users", "view-users", "view-clients"].include?(role["name"]) }
        print JSON.generate(selected)
      '
  )"

  curl -fsS -X POST \
    "$base_url/admin/realms/$lookup_realm/users/$service_account_user_id/role-mappings/clients/$realm_management_client_id" \
    -H "Authorization: Bearer $admin_token" \
    -H "Content-Type: application/json" \
    -d "$role_payload" >/dev/null
}
