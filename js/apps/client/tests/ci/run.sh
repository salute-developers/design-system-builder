#!/usr/bin/env bash
set -euo pipefail

# Linux entrypoint. Все изменяемые ресурсы принадлежат одному run/attempt.
[[ $# == 3 && ( "$1" == full || "$1" == failed || "$1" == cleanup ) ]] || {
  echo 'Usage: bash run.sh full|failed|cleanup CHECKOUT ARTIFACT_DIRECTORY' >&2; exit 2;
}
[[ "$(uname -s)" == Linux ]] || { echo 'Требуется Linux runner' >&2; exit 2; }
action="$1"
root="$(realpath "$2")"
out="$(realpath -m "$3")"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[[ "$out" != "$root" && "$out" != / && "$out" != "$here" ]] || exit 2
[[ "${E2E_RUN_ID:-}" =~ ^[1-9][0-9]*$ && "${E2E_RUN_ATTEMPT:-}" =~ ^[1-9][0-9]*$ ]] || {
  echo 'Задайте числовые E2E_RUN_ID и E2E_RUN_ATTEMPT' >&2; exit 2;
}
project="dsb-e2e-$E2E_RUN_ID-$E2E_RUN_ATTEMPT"
mkdir -p "$out"

# Не наследовать пользовательские переназначения стенда и переменные сборки UI.
for key in ${!DS_@} ${!DSB_@} ${!DSBUILDER_@} ${!COMPOSE_@} ${!BACKEND_@} ${!KEYCLOAK_@} ${!DOCUMENTATION_@} ${!MINIO_@} ${!PROJECTS_@} ${!AI_@} ${!VITE_@}; do
  unset "$key"
done
unset JAVA_TOOL_OPTIONS NODE_OPTIONS PWDEBUG NODE_TLS_REJECT_UNAUTHORIZED
export CI=true COMPOSE_PROJECT_NAME="$project" BACKEND_IMAGE="$project:test"
export COMPOSE_DISABLE_ENV_FILE=true COMPOSE_CMD="docker compose --env-file /dev/null --project-name $project"
export GATEWAY_URL=http://localhost:8080 DSBUILDER_GATEWAY_URL=http://localhost:8080
export DSBUILDER_CLI="$root/frontend-kt/cli/build/install/cli-jvm/bin/dsbuilder"
export DSBUILDER_ANALYTICS_DISABLED=1 VITE_METRICA_ENABLED=false VITE_AI_CHAT_ENABLED=false AI_ENABLED=false
export DSB_E2E_GATEWAY_BASE_URL=http://localhost:8080/ DSB_E2E_CLIENT_ID=dsbuilder-api
export DSB_E2E_USERNAME=user@example.com DSB_E2E_PASSWORD=password DSB_E2E_ALLOW_MUTATIONS=true
export DSB_E2E_MEMBER_USERNAME=user2@example.com DSB_E2E_MEMBER_PASSWORD=password
export DSB_E2E_PROJECT_NAME="$project"
export COMPOSE_PREVIEW_PLUGIN_ZIP="$root/local-dev/compose-preview/preview-compose-plugin.zip"
export WEB_PREVIEW_PLUGIN_ZIP="$root/local-dev/web-preview/preview-web-plugin.zip"
client="$root/js/apps/client"
compose=(docker compose --env-file /dev/null --project-name "$project" -f "$root/backend-kt/docker-compose.local.yml")
active=''
raw=''
version=unknown
private="$(mktemp -d "${RUNNER_TEMP:-/tmp}/dsb-e2e.XXXXXXXX")"

stop_active() {
  if [[ -n "$active" ]]; then
    kill -TERM -- "-$active" 2>/dev/null || true
    wait "$active" 2>/dev/null || true
    active=''
  fi
}
flush_log() {
  if [[ -n "$raw" && -f "$raw" ]]; then
    node "$here/results.mjs" redact "$raw" "$out/$(basename "${raw%.raw}").log"
    cat "$out/$(basename "${raw%.raw}").log"
    rm -f -- "$raw"
    raw=''
  fi
}
stage() {
  local name="$1" seconds="$2" started rc=0
  shift 2
  started=$SECONDS
  echo "[e2e-ci] $name"
  raw="$private/$name.raw"
  timeout --signal=TERM --kill-after=15s "$seconds" "$@" >"$raw" 2>&1 &
  active=$!
  wait "$active" || rc=$?
  active=''
  flush_log
  printf '%s\t%s\t%s\n' "$name" "$((SECONDS-started))" "$rc" >> "$out/timings.tsv"
  return "$rc"
}
cleanup() {
  [[ -f "$out/stack-owned.txt" ]] || { echo 'not-started' > "$out/cleanup.txt"; return 0; }
  [[ "$(cat "$out/stack-owned.txt")" == "$project" ]] || return 1
  local rc=0 remaining kind
  local -a containers=()
  # Диагностика необязательна для удаления; stdout фильтруется перед сохранением.
  timeout 30 "${compose[@]}" logs --no-color --tail 500 >"$private/services.raw" 2>&1 || true
  node "$here/results.mjs" redact "$private/services.raw" "$private/services.clean" || rc=1
  cat "$private/services.clean" >> "$out/services.log" || rc=1
  timeout 20 "${compose[@]}" ps -a >> "$out/docker-status.log" 2>&1 || true
  mapfile -t containers < <(timeout 20 docker ps -q --filter "label=com.docker.compose.project=$project")
  if [[ ${#containers[@]} -gt 0 ]]; then
    timeout 20 docker stats --no-stream "${containers[@]}" >> "$out/docker-stats.log" 2>&1 || true
  fi
  timeout 180 "${compose[@]}" down --volumes --remove-orphans --timeout 70 >>"$out/docker-cleanup.log" 2>&1 || rc=1
  for kind in container network volume; do
    local -a list=(docker "$kind" ls -q)
    [[ "$kind" != container ]] || list+=(-a)
    remaining="$(timeout 20 "${list[@]}" --filter "label=com.docker.compose.project=$project")" || rc=1
    [[ -z "$remaining" ]] || rc=1
  done
  if timeout 20 docker image inspect "$BACKEND_IMAGE" >/dev/null 2>&1; then
    timeout 30 docker image rm "$BACKEND_IMAGE" >> "$out/docker-cleanup.log" 2>&1 || rc=1
  fi
  if [[ "$rc" == 0 ]]; then echo passed > "$out/cleanup.txt"; else echo failed > "$out/cleanup.txt"; fi
  return "$rc"
}
collect() {
  [[ -f "$out/tests-started.txt" ]] || return 0
  if [[ -f "$client/test-results/product-report.json" ]]; then
    node "$here/results.mjs" redact "$client/test-results/product-report.json" "$out/product-report.json"
  fi
  if [[ -d "$client/playwright-report/product" ]]; then cp -R "$client/playwright-report/product" "$out/html"; fi
  if [[ -d "$client/test-results/product" ]]; then cp -R "$client/test-results/product" "$out/test-results"; fi
}
finish() {
  local rc=$? cleanup_rc=0
  trap - EXIT INT TERM
  set +e
  stop_active
  flush_log || { [[ "$rc" != 0 ]] || rc=1; }
  collect || { [[ "$rc" != 0 ]] || rc=1; }
  echo "$rc" > "$out/status.txt"
  cleanup || cleanup_rc=$?
  env -u GITHUB_STEP_SUMMARY node "$here/results.mjs" finalize "$out" "$version" || { [[ "$rc" != 0 ]] || rc=1; }
  [[ "$rc" != 0 || "$cleanup_rc" == 0 ]] || rc=$cleanup_rc
  rm -rf -- "$private"
  exit "$rc"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ "$action" == cleanup ]]; then
  trap - EXIT
  rc=0
  cleanup || rc=$?
  rm -rf -- "$private"
  exit "$rc"
fi
for tool in node docker timeout ruby python3 curl git; do command -v "$tool" >/dev/null || { echo "Нет $tool" >&2; exit 2; }; done
# Чистый checkout не должен читать файлы конфигурации разработчика.
for file in "$root/backend-kt/identity-gateway/.env.local" "$root/backend-kt/.env" "$client"/.env*; do
  [[ ! -f "$file" || "$file" == *.example ]] || { echo 'Найден локальный .env, нужен чистый checkout' >&2; exit 2; }
done
[[ "$(git -C "$root" rev-parse HEAD)" == "$(node -p "JSON.parse(require('fs').readFileSync(process.argv[1],'utf8')).testedSha" "$out/input.json")" ]] || { echo 'Checkout SHA не совпадает с выбранным' >&2; exit 2; }
version="$(node -p "require(process.argv[1]).version" "$client/node_modules/playwright/package.json")"
export E2E_DISCOVERY_FILE="$out/discovery.json"
(cd "$client" && node scripts/e2e.mjs --list --reporter="$here/discovery-reporter.mjs")
export PLAYWRIGHT_LAST_RUN_OUTPUT_FILE="$private/last-run.json"
args=(--workers=1 --retries=1)
if [[ "$action" == failed ]]; then
  node "$here/results.mjs" select "$out" "$version"
  cp "$out/filter.json" "$PLAYWRIGHT_LAST_RUN_OUTPUT_FILE"
  args+=(--last-failed)
fi
"${compose[@]}" config --format json > "$private/compose.json"
node "$here/stack.mjs" config "$private/compose.json" "$project"
node "$here/stack.mjs" ports
# Маркер записывается до up: частичный старт тоже требует cleanup.
printf '%s\n' "$project" > "$out/stack-owned.txt"
cd "$root"
stage cli-build 1800 ./frontend-kt/gradlew -p frontend-kt :cli:installJvmDist
stage backend-setup 2700 ./setup-local.sh --backend-only
stage bootstrap 300 ./backend-kt/bootstrap-base.sh
stage compose-plugin 300 ./publish-preview-plugin.sh --platform compose --channel dev --from "$COMPOSE_PREVIEW_PLUGIN_ZIP" --register-core
stage web-plugin 300 ./publish-preview-plugin.sh --platform react --channel dev --from "$WEB_PREVIEW_PLUGIN_ZIP"
stage icons 300 ./publish-local-icons.sh --from "$root/local-dev/icons/icons-manifest.json"
stage backend-gradle-stop 60 ./backend-kt/gradlew -p backend-kt --stop
stage cli-gradle-stop 60 ./frontend-kt/gradlew -p frontend-kt --stop
stage services-ready 240 "${compose[@]}" up --no-build --wait --wait-timeout 180
stage resources-ready 180 node "$here/stack.mjs" ready
sha256sum "$COMPOSE_PREVIEW_PLUGIN_ZIP" "$WEB_PREVIEW_PLUGIN_ZIP" > "$out/assets.sha256"
"${compose[@]}" images > "$out/images.log"
cd "$client"
touch "$out/tests-started.txt"
stage playwright 5400 npm run test:e2e -- "${args[@]}"
