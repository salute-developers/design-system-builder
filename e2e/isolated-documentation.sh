#!/usr/bin/env bash
# Выполняется tools/e2e в одноразовом Compose-проекте без настроек внешних сервисов.
set -euo pipefail

endpoint="$(docker context inspect --format '{{(index .Endpoints "docker").Host}}')"
case "$endpoint" in
  unix://*|npipe://*) ;;
  *) echo "Use a local Docker context for the isolated documentation test" >&2; exit 1 ;;
esac
root="$(cd "$E2E_ROOT/.." && pwd)"
source "$E2E_ROOT/lib/common.sh"
log() { e2e_log "$@"; }
source "$root/backend-kt/scripts/local-java.sh"
source "$root/backend-kt/scripts/local-keycloak.sh"
e2e_require ruby
ensure_jdk_17
COMPOSE_PROJECT_NAME="dsb-docs-$(python3 -c 'import uuid; print(uuid.uuid4())')"
export COMPOSE_PROJECT_NAME
port="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export BACKEND_HTTP_PORT="127.0.0.1:$port"
export E2E_GATEWAY_URL="http://localhost:$port"
export KEYCLOAK_ISSUER="$E2E_GATEWAY_URL/realms/dsbuilder" BACKEND_PUBLIC_URL="$E2E_GATEWAY_URL"
export DOCUMENTATION_CLEANUP_ENABLED=false DOCUMENTATION_CLEANUP_GRACE_SECONDS=2
export COMPOSE_DISABLE_ENV_FILE=1

"$root/backend-kt/gradlew" -p "$root/backend-kt/app" shadowJar
jars=("$root"/backend-kt/app/build/libs/*-all.jar)
[[ ${#jars[@]} == 1 && -f "${jars[0]}" ]] || { echo "Expected a single backend fat jar" >&2; exit 1; }
export E2E_BACKEND_COMPOSE_OVERRIDE="$E2E_ARTIFACTS_DIR/compose.override.yml"
export E2E_BACKEND_JAR="${jars[0]}"
# Можно повторно использовать локальный runtime-образ. Тестируется JAR текущей рабочей копии.
cat > "$E2E_ARTIFACTS_DIR/compose.override.yml" <<'YAML'
services:
  ds-db:
    ports: !reset []
  documentation-db:
    ports: !reset []
  keycloak:
    ports: !reset []
  minio:
    ports: !reset []
  backend:
    volumes:
      - "${E2E_BACKEND_JAR}:/app/backend.jar:ro"
YAML
compose=(docker compose -f "$root/backend-kt/docker-compose.local.yml" -f "$E2E_ARTIFACTS_DIR/compose.override.yml")
finish() {
  local status=$?
  if [[ "$status" != 0 ]]; then
    "${compose[@]}" logs --no-color > "$E2E_ARTIFACTS_DIR/backend-docker.log" || true
    local container
    while IFS= read -r container; do
      [[ -n "$container" ]] || continue
      docker inspect --format '{{json .State.Health}}' "$container" \
        > "$E2E_ARTIFACTS_DIR/health-$container.json" || true
    done < <("${compose[@]}" ps --all --quiet)
  fi
  local cleanup_status=0
  "${compose[@]}" down --volumes || cleanup_status=$?
  [[ "$status" != 0 ]] || status="$cleanup_status"
  exit "$status"
}
trap finish EXIT
for spec in backend:dsbuilder-backend:dev minio:dsbuilder-minio:local minio-init:dsbuilder-minio-mc:local; do
  docker image inspect "${spec#*:}" >/dev/null 2>&1 || "${compose[@]}" build "${spec%%:*}"
done
"${compose[@]}" up --no-build --wait --wait-timeout 900 backend
bootstrap_projects_lookup_client "$E2E_GATEWAY_URL"
DSBUILDER_GATEWAY_URL="$E2E_GATEWAY_URL" "$root/backend-kt/bootstrap-base.sh" --import-core-request \
  "$root/backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json"
DSBUILDER_GATEWAY_URL="$E2E_GATEWAY_URL" "$root/backend-kt/bootstrap-base.sh" --import-web-core
"$E2E_ROOT/seed/common.sh"
"$E2E_ROOT/scenarios/documentation-publication-lifecycle.sh"
